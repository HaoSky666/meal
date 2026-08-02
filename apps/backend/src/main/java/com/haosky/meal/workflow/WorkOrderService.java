package com.haosky.meal.workflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haosky.meal.common.ApiException;
import com.haosky.meal.security.MealPrincipal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkOrderService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public WorkOrderService(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc = jdbc; this.json = json; }

    public List<Map<String, Object>> mine(MealPrincipal principal, String status) {
        String statusSql = status == null || status.isBlank() ? "" : " AND wo.status=?";
        Object[] args = statusSql.isEmpty() ? new Object[]{principal.tenantId(), principal.userId(), principal.userId()} : new Object[]{principal.tenantId(), principal.userId(), principal.userId(), status};
        return jdbc.query("""
                SELECT DISTINCT wo.id FROM work_order wo
                LEFT JOIN work_order_candidate c ON c.work_order_id=wo.id AND c.target_type='USER'
                WHERE wo.tenant_id=? AND (c.target_id=? OR wo.assignee_id=?)
                """ + statusSql + " ORDER BY wo.id", (rs, row) -> detail(principal, rs.getObject(1, UUID.class)), args);
    }

    public List<Map<String, Object>> managed(MealPrincipal principal, String status, UUID storeId) {
        StringBuilder sql = new StringBuilder("SELECT wo.id FROM work_order wo WHERE wo.tenant_id=?");
        List<Object> args = new java.util.ArrayList<>();
        args.add(principal.tenantId());
        if (status != null && !status.isBlank()) { sql.append(" AND wo.status=?"); args.add(status); }
        if (storeId != null) { sql.append(" AND wo.store_id=?"); args.add(storeId); }
        sql.append(" ORDER BY wo.created_at DESC");
        return jdbc.query(sql.toString(), (rs, row) -> managedDetail(principal, rs.getObject(1, UUID.class)), args.toArray());
    }

    public Map<String, Object> sync(MealPrincipal principal, long cursor) {
        List<Map<String, Object>> events = jdbc.queryForList("SELECT sequence_id,event_type,payload::text,created_at FROM outbox_event WHERE tenant_id=? AND sequence_id>? ORDER BY sequence_id LIMIT 100", principal.tenantId(), Math.max(0, cursor));
        events.forEach(event -> event.put("payload", parse((String) event.get("payload"))));
        long next = events.isEmpty() ? cursor : ((Number) events.getLast().get("sequence_id")).longValue();
        return Map.of("cursor", next, "events", events, "workOrders", mine(principal, null));
    }

    public Map<String, Object> detail(MealPrincipal principal, UUID id) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT wo.*,o.order_no,o.note,o.created_at order_created_at,u.name assignee_name,s.name store_name,g.name group_name
                FROM work_order wo JOIN customer_order o ON o.id=wo.order_id JOIN store s ON s.id=wo.store_id
                JOIN handling_group g ON g.id=wo.group_id LEFT JOIN app_user u ON u.id=wo.assignee_id
                WHERE wo.id=? AND wo.tenant_id=? AND (wo.assignee_id=? OR EXISTS(SELECT 1 FROM work_order_candidate c WHERE c.work_order_id=wo.id AND c.target_type='USER' AND c.target_id=?))
                """, id, principal.tenantId(), principal.userId(), principal.userId());
        if (rows.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "WORK_ORDER_NOT_FOUND", "工单不存在或无权访问");
        Map<String, Object> result = new LinkedHashMap<>(rows.getFirst());
        result.put("items", jdbc.query("""
                SELECT oi.quantity,oi.snapshot::text,oi.recipe_snapshot::text FROM work_order_item wi JOIN order_item oi ON oi.id=wi.order_item_id WHERE wi.work_order_id=?
                """, (rs, row) -> Map.of("quantity", rs.getInt("quantity"), "snapshot", parse(rs.getString("snapshot")), "recipeSnapshot", normalizeRecipeSnapshot(parse(rs.getString("recipe_snapshot")))), id));
        return result;
    }

    public Map<String, Object> managedDetail(MealPrincipal principal, UUID id) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT wo.*,o.order_no,o.note,o.order_type,o.total_amount,o.created_at order_created_at,
                       u.name assignee_name,s.name store_name,g.name group_name
                FROM work_order wo JOIN customer_order o ON o.id=wo.order_id
                JOIN store s ON s.id=wo.store_id JOIN handling_group g ON g.id=wo.group_id
                LEFT JOIN app_user u ON u.id=wo.assignee_id
                WHERE wo.id=? AND wo.tenant_id=?
                """, id, principal.tenantId());
        if (rows.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "WORK_ORDER_NOT_FOUND", "工单不存在");
        Map<String, Object> result = new LinkedHashMap<>(rows.getFirst());
        result.put("items", workItems(id));
        return result;
    }

    @Transactional
    public Map<String, Object> managedAccept(MealPrincipal principal, UUID id, int version) {
        int changed = jdbc.update("UPDATE work_order SET assignee_id=?,status='PROCESSING',accepted_at=now(),version=version+1 WHERE id=? AND tenant_id=? AND status='PENDING' AND assignee_id IS NULL AND version=?",
                principal.userId(), id, principal.tenantId(), version);
        if (changed == 0) throw new ApiException(HttpStatus.CONFLICT, "WORK_ORDER_ALREADY_ACCEPTED", "工单已被接走或版本已变化");
        UUID orderId = jdbc.queryForObject("SELECT order_id FROM work_order WHERE id=?", UUID.class, id);
        changeOrder(principal, orderId, "PROCESSING", "PC 工作台接单");
        event(principal, id, "WORK_ORDER_ACCEPTED", Map.of("workOrderId", id, "orderId", orderId, "assigneeId", principal.userId()));
        return managedDetail(principal, id);
    }

    @Transactional
    public Map<String, Object> managedComplete(MealPrincipal principal, UUID id, int version) {
        int changed = jdbc.update("UPDATE work_order SET status='COMPLETED',completed_at=now(),version=version+1 WHERE id=? AND tenant_id=? AND assignee_id=? AND status='PROCESSING' AND version=?",
                id, principal.tenantId(), principal.userId(), version);
        if (changed == 0) throw new ApiException(HttpStatus.CONFLICT, "VERSION_CONFLICT", "工单状态或版本已变化");
        UUID orderId = jdbc.queryForObject("SELECT order_id FROM work_order WHERE id=?", UUID.class, id);
        Integer remaining = jdbc.queryForObject("SELECT count(*) FROM work_order WHERE order_id=? AND required AND status<>'COMPLETED'", Integer.class, orderId);
        changeOrder(principal, orderId, remaining != null && remaining == 0 ? "COMPLETED" : "PROCESSING", "PC 工作台处理完成");
        event(principal, id, "WORK_ORDER_COMPLETED", Map.of("workOrderId", id, "orderId", orderId));
        return managedDetail(principal, id);
    }

    private List<Map<String, Object>> workItems(UUID id) {
        return jdbc.query("""
                SELECT oi.quantity,oi.snapshot::text,oi.recipe_snapshot::text
                FROM work_order_item wi JOIN order_item oi ON oi.id=wi.order_item_id WHERE wi.work_order_id=?
                """, (rs, row) -> Map.of("quantity", rs.getInt("quantity"), "snapshot", parse(rs.getString("snapshot")), "recipeSnapshot", normalizeRecipeSnapshot(parse(rs.getString("recipe_snapshot")))), id);
    }

    @Transactional
    public Map<String, Object> accept(MealPrincipal principal, UUID id, int version) {
        int changed = jdbc.update("""
                UPDATE work_order SET assignee_id=?,status='PROCESSING',accepted_at=now(),version=version+1
                WHERE id=? AND tenant_id=? AND status='PENDING' AND assignee_id IS NULL AND version=?
                  AND EXISTS(SELECT 1 FROM work_order_candidate c WHERE c.work_order_id=work_order.id AND c.target_type='USER' AND c.target_id=?)
                """, principal.userId(), id, principal.tenantId(), version, principal.userId());
        if (changed == 0) throw new ApiException(HttpStatus.CONFLICT, "WORK_ORDER_ALREADY_ACCEPTED", "工单已被接走或版本已变化");
        UUID orderId = jdbc.queryForObject("SELECT order_id FROM work_order WHERE id=?", UUID.class, id);
        changeOrder(principal, orderId, "PROCESSING", "工单已接单");
        event(principal, id, "WORK_ORDER_ACCEPTED", Map.of("workOrderId", id, "orderId", orderId, "assigneeId", principal.userId()));
        return detail(principal, id);
    }

    @Transactional
    public Map<String, Object> complete(MealPrincipal principal, UUID id, int version) {
        int changed = jdbc.update("UPDATE work_order SET status='COMPLETED',completed_at=now(),version=version+1 WHERE id=? AND tenant_id=? AND assignee_id=? AND status='PROCESSING' AND version=?", id, principal.tenantId(), principal.userId(), version);
        if (changed == 0) throw new ApiException(HttpStatus.CONFLICT, "VERSION_CONFLICT", "工单状态或版本已变化");
        UUID orderId = jdbc.queryForObject("SELECT order_id FROM work_order WHERE id=?", UUID.class, id);
        Integer remaining = jdbc.queryForObject("SELECT count(*) FROM work_order WHERE order_id=? AND required AND status<>'COMPLETED'", Integer.class, orderId);
        changeOrder(principal, orderId, remaining != null && remaining == 0 ? "COMPLETED" : "PROCESSING", "工单处理完成");
        event(principal, id, "WORK_ORDER_COMPLETED", Map.of("workOrderId", id, "orderId", orderId));
        return detail(principal, id);
    }

    @Transactional
    public Map<String, Object> exception(MealPrincipal principal, UUID id, int version, String reason) {
        int changed = jdbc.update("UPDATE work_order SET status='EXCEPTION',exception_reason=?,version=version+1 WHERE id=? AND tenant_id=? AND assignee_id=? AND status='PROCESSING' AND version=?", reason, id, principal.tenantId(), principal.userId(), version);
        if (changed == 0) throw new ApiException(HttpStatus.CONFLICT, "VERSION_CONFLICT", "工单状态或版本已变化");
        UUID orderId = jdbc.queryForObject("SELECT order_id FROM work_order WHERE id=?", UUID.class, id);
        changeOrder(principal, orderId, "EXCEPTION", reason);
        event(principal, id, "WORK_ORDER_EXCEPTION", Map.of("workOrderId", id, "orderId", orderId, "reason", reason));
        return detail(principal, id);
    }

    private void changeOrder(MealPrincipal principal, UUID orderId, String next, String reason) {
        String current = jdbc.queryForObject("SELECT status FROM customer_order WHERE id=? FOR UPDATE", String.class, orderId);
        if (!next.equals(current)) {
            jdbc.update("UPDATE customer_order SET status=?,version=version+1,updated_at=now() WHERE id=?", next, orderId);
            jdbc.update("INSERT INTO order_status_history(tenant_id,order_id,from_status,to_status,operator_id,reason) VALUES (?,?,?,?,?,?)", principal.tenantId(), orderId, current, next, principal.userId(), reason);
        }
    }
    private void event(MealPrincipal principal, UUID aggregate, String type, Object payload) { jdbc.update("INSERT INTO outbox_event(tenant_id,aggregate_id,event_type,payload,status) VALUES (?,?,?,CAST(? AS jsonb),'PENDING')", principal.tenantId(), aggregate, type, toJson(payload)); }
    private Object parse(String value) { try { return json.readValue(value, Object.class); } catch (Exception exception) { throw new IllegalStateException(exception); } }
    private Object normalizeRecipeSnapshot(Object value) { return value instanceof List<?> list ? Map.of("description", "", "tips", "", "ingredients", List.of(), "steps", list) : value; }
    private String toJson(Object value) { try { return json.writeValueAsString(value); } catch (Exception exception) { throw new IllegalStateException(exception); } }
}
