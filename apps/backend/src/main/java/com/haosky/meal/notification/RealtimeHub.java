package com.haosky.meal.notification;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Component
public class RealtimeHub {
    private final SimpMessagingTemplate messaging;
    private final Map<UUID, Set<SseEmitter>> emitters = new ConcurrentHashMap<>();
    public RealtimeHub(SimpMessagingTemplate messaging) { this.messaging = messaging; }

    public SseEmitter subscribe(UUID tenantId) {
        SseEmitter emitter = new SseEmitter(30 * 60_000L);
        emitters.computeIfAbsent(tenantId, ignored -> ConcurrentHashMap.newKeySet()).add(emitter);
        Runnable cleanup = () -> emitters.getOrDefault(tenantId, Set.of()).remove(emitter);
        emitter.onCompletion(cleanup); emitter.onTimeout(cleanup); emitter.onError(error -> cleanup.run());
        try { emitter.send(SseEmitter.event().name("connected").data(Map.of("connected", true))); } catch (IOException ignored) { cleanup.run(); }
        return emitter;
    }

    public void publish(UUID tenantId, Object event) {
        messaging.convertAndSend("/topic/tenant/" + tenantId, event);
        for (SseEmitter emitter : emitters.getOrDefault(tenantId, Set.of())) {
            try { emitter.send(SseEmitter.event().name("business-event").data(event)); }
            catch (IOException exception) { emitter.complete(); }
        }
    }
}
