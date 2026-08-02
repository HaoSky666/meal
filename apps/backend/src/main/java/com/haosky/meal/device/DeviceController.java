package com.haosky.meal.device;

import com.haosky.meal.security.MealPrincipal;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/devices")
public class DeviceController {
    private final JdbcTemplate jdbc;
    public DeviceController(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    @PostMapping Map<String, Object> register(@AuthenticationPrincipal MealPrincipal principal, @RequestBody DeviceRequest request) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO device(id,tenant_id,user_id,app_type,device_id,push_channel,push_token,status,last_seen_at)
                VALUES (?,?,?,?,?,?,?,?,now()) ON CONFLICT(user_id,app_type,device_id)
                DO UPDATE SET push_channel=excluded.push_channel,push_token=excluded.push_token,status='ACTIVE',last_seen_at=now()
                """, id, principal.tenantId(), principal.userId(), request.appType(), request.deviceId(), request.pushChannel(), request.pushToken(), "ACTIVE");
        return Map.of("registered", true);
    }
    @DeleteMapping("/{deviceId}") void disable(@AuthenticationPrincipal MealPrincipal principal, @PathVariable String deviceId) { jdbc.update("UPDATE device SET status='DISABLED' WHERE tenant_id=? AND user_id=? AND device_id=?", principal.tenantId(), principal.userId(), deviceId); }
    public record DeviceRequest(String appType, String deviceId, String pushChannel, String pushToken) {}
}
