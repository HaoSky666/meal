package com.haosky.meal.iam;

import com.haosky.meal.security.MealPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService auth;
    public AuthController(AuthService auth) { this.auth = auth; }

    @PostMapping("/login") Map<String, Object> login(@Valid @RequestBody LoginRequest request) { return auth.login(request.account(), request.password(), request.deviceId()); }
    @PostMapping("/register") Map<String, Object> register(@Valid @RequestBody RegisterRequest request) { return auth.register(request.account(), request.name(), request.password(), request.deviceId()); }
    @PostMapping("/refresh") Map<String, Object> refresh(@Valid @RequestBody RefreshRequest request) { return auth.refresh(request.refreshToken(), request.deviceId()); }
    @PostMapping("/logout") ResponseEntity<Void> logout(@RequestBody RefreshRequest request) { auth.logout(request.refreshToken()); return ResponseEntity.noContent().build(); }
    @GetMapping("/me") MealPrincipal me(@AuthenticationPrincipal MealPrincipal principal) { return principal; }

    public record LoginRequest(@NotBlank(message="账号不能为空") String account, @NotBlank(message="密码不能为空") String password, String deviceId) {}
    public record RegisterRequest(
            @NotBlank(message="账号不能为空") @Pattern(regexp="^[A-Za-z0-9_]{4,30}$", message="账号只能使用4至30位字母、数字或下划线") String account,
            @NotBlank(message="昵称不能为空") @Size(max=30, message="昵称不能超过30个字符") String name,
            @NotBlank(message="密码不能为空") @Size(min=8, max=64, message="密码长度必须为8至64位")
            @Pattern(regexp="^(?=.*[A-Za-z])(?=.*[0-9]).+$", message="密码必须同时包含字母和数字") String password,
            String deviceId) {}
    public record RefreshRequest(@NotBlank(message="刷新令牌不能为空") String refreshToken, String deviceId) {}
}
