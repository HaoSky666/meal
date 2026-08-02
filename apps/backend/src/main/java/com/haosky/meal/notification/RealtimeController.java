package com.haosky.meal.notification;

import com.haosky.meal.security.MealPrincipal;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
public class RealtimeController {
    private final RealtimeHub hub;
    public RealtimeController(RealtimeHub hub) { this.hub = hub; }
    @GetMapping(value="/api/events", produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter events(@AuthenticationPrincipal MealPrincipal principal) { return hub.subscribe(principal.tenantId()); }
}
