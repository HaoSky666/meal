package com.haosky.meal.notification;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class UnifiedPushGateway implements PushGateway {
    private final String endpoint;
    private final String bearerToken;
    private final RestClient http = RestClient.create();
    public UnifiedPushGateway(@Value("${meal.push.endpoint}") String endpoint, @Value("${meal.push.token}") String bearerToken) { this.endpoint = endpoint; this.bearerToken = bearerToken; }

    @Override
    public boolean deliver(String channel, String token, Map<String, Object> event) {
        if (endpoint == null || endpoint.isBlank() || token == null || token.isBlank()) return false;
        http.post().uri(endpoint).contentType(MediaType.APPLICATION_JSON).headers(headers -> { if (!bearerToken.isBlank()) headers.setBearerAuth(bearerToken); })
                .body(Map.of("channel", channel, "token", token, "event", event)).retrieve().toBodilessEntity();
        return true;
    }
}
