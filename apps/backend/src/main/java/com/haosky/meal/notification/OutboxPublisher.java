package com.haosky.meal.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name="meal.outbox.enabled", havingValue="true", matchIfMissing=true)
public class OutboxPublisher {
    private final JdbcTemplate jdbc;
    private final RabbitTemplate rabbit;
    private final ObjectMapper json;
    private final RealtimeHub realtime;
    private final PushGateway push;
    public OutboxPublisher(JdbcTemplate jdbc, RabbitTemplate rabbit, ObjectMapper json, RealtimeHub realtime, PushGateway push) { this.jdbc = jdbc; this.rabbit = rabbit; this.json = json; this.realtime = realtime; this.push = push; }

    @Scheduled(fixedDelay=500)
    @Transactional
    public void publishBatch() {
        List<Map<String, Object>> events = jdbc.queryForList("""
                SELECT id,tenant_id,event_type,payload::text,retry_count FROM outbox_event
                WHERE status IN ('PENDING','RETRY') AND (next_retry_at IS NULL OR next_retry_at<=now())
                ORDER BY created_at LIMIT 50 FOR UPDATE SKIP LOCKED
                """);
        for (Map<String, Object> event : events) {
            UUID id = (UUID) event.get("id");
            UUID tenantId = (UUID) event.get("tenant_id");
            try {
                Map<String, Object> envelope = Map.of("eventId", id, "tenantId", tenantId, "eventType", event.get("event_type"), "payload", json.readValue((String) event.get("payload"), Object.class));
                rabbit.convertAndSend(RabbitConfig.EXCHANGE, "tenant." + tenantId, envelope);
                jdbc.update("UPDATE outbox_event SET status='PUBLISHED',published_at=now() WHERE id=?", id);
                jdbc.update("INSERT INTO notification_log(tenant_id,event_id,channel,status,retry_count) VALUES (?,?,?,?,?)", tenantId, id, "RABBITMQ", "SENT", event.get("retry_count"));
            } catch (Exception exception) {
                int retry = ((Number) event.get("retry_count")).intValue() + 1;
                String status = retry >= 8 ? "DEAD" : "RETRY";
                jdbc.update("UPDATE outbox_event SET status=?,retry_count=?,next_retry_at=now()+(? * interval '1 second') WHERE id=?", status, retry, Math.min(300, 1 << Math.min(retry, 8)), id);
                jdbc.update("INSERT INTO notification_log(tenant_id,event_id,channel,status,error_message,retry_count) VALUES (?,?,?,?,?,?)", tenantId, id, "RABBITMQ", "FAILED", exception.getMessage(), retry);
            }
        }
    }

    @RabbitListener(queues=RabbitConfig.ONLINE_QUEUE)
    public void relay(Map<String, Object> event) {
        UUID tenantId = UUID.fromString(event.get("tenantId").toString());
        UUID eventId = UUID.fromString(event.get("eventId").toString());
        realtime.publish(tenantId, event);
        jdbc.queryForList("SELECT id,push_channel,push_token FROM device WHERE tenant_id=? AND status='ACTIVE' AND push_token IS NOT NULL", tenantId).forEach(device -> {
            try {
                boolean delivered = push.deliver(String.valueOf(device.get("push_channel")), String.valueOf(device.get("push_token")), event);
                jdbc.update("INSERT INTO notification_log(tenant_id,event_id,channel,receiver_id,status) VALUES (?,?,?,?,?)", tenantId, eventId, "UNIFIED_PUSH", device.get("id"), delivered ? "SENT" : "SKIPPED");
            } catch (RuntimeException exception) {
                jdbc.update("INSERT INTO notification_log(tenant_id,event_id,channel,receiver_id,status,error_message) VALUES (?,?,?,?,?,?)", tenantId, eventId, "UNIFIED_PUSH", device.get("id"), "FAILED", exception.getMessage());
            }
        });
    }
}
