package com.haosky.meal.iam;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haosky.meal.common.ApiException;
import com.haosky.meal.security.JwtService;
import com.haosky.meal.security.MealPrincipal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final JwtService jwt;
    private final ObjectMapper json;
    private final long refreshDays;
    private final SecureRandom random = new SecureRandom();

    public AuthService(JdbcTemplate jdbc, PasswordEncoder passwords, JwtService jwt, ObjectMapper json,
                       @Value("${meal.refresh-token-days}") long refreshDays) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.jwt = jwt;
        this.json = json;
        this.refreshDays = refreshDays;
    }

    @Transactional
    public Map<String, Object> login(String account, String password, String deviceId) {
        List<UserRow> users = jdbc.query("""
                SELECT u.id,u.tenant_id,u.name,u.user_type,u.password_hash,r.permissions::text
                FROM app_user u JOIN role r ON r.id=u.role_id
                WHERE u.account=? AND u.status='ACTIVE'
                """, this::mapUser, account == null ? "" : account.trim());
        if (users.size() != 1 || !passwords.matches(password == null ? "" : password, users.getFirst().passwordHash())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "账号或密码错误");
        }
        return issue(users.getFirst(), deviceId);
    }

    @Transactional
    public Map<String, Object> register(String account, String name, String password, String deviceId) {
        String normalizedAccount = account == null ? "" : account.trim().toLowerCase(java.util.Locale.ROOT);
        List<RegistrationScope> scopes = jdbc.query("""
                SELECT t.id tenant_id,r.id role_id,r.permissions::text
                FROM tenant t JOIN role r ON r.tenant_id=t.id AND r.code='CUSTOMER'
                WHERE t.status='ACTIVE'
                ORDER BY t.id
                """, this::mapRegistrationScope);
        if (scopes.size() != 1) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REGISTRATION_UNAVAILABLE", "当前暂不开放自助注册");
        Integer exists = jdbc.queryForObject("SELECT count(*) FROM app_user WHERE lower(account)=lower(?)", Integer.class, normalizedAccount);
        if (exists != null && exists > 0) throw new ApiException(HttpStatus.CONFLICT, "ACCOUNT_EXISTS", "该账号已被注册");

        RegistrationScope scope = scopes.getFirst();
        UUID userId = UUID.randomUUID();
        int created = jdbc.update("""
                INSERT INTO app_user(id,tenant_id,account,name,password_hash,user_type,role_id,status)
                VALUES (?,?,?,?,?,'CUSTOMER',?,'ACTIVE') ON CONFLICT (tenant_id,account) DO NOTHING
                """, userId, scope.tenantId(), normalizedAccount, name.trim(), passwords.encode(password), scope.roleId());
        if (created != 1) throw new ApiException(HttpStatus.CONFLICT, "ACCOUNT_EXISTS", "该账号已被注册");
        jdbc.update("""
                INSERT INTO audit_log(tenant_id,operator_id,action,target_type,target_id,after_data,device)
                VALUES (?,?,?,?,?,CAST(? AS jsonb),?)
                """, scope.tenantId(), userId, "CUSTOMER_REGISTER", "USER", userId.toString(),
                writeJson(Map.of("account", normalizedAccount, "name", name.trim(), "userType", "CUSTOMER")), deviceId == null ? "" : deviceId);
        return issue(new UserRow(userId, scope.tenantId(), name.trim(), "CUSTOMER", "", scope.permissions()), deviceId);
    }

    @Transactional
    public Map<String, Object> refresh(String refreshToken, String deviceId) {
        String hash = sha256(refreshToken == null ? "" : refreshToken);
        List<UserRow> users = jdbc.query("""
                SELECT u.id,u.tenant_id,u.name,u.user_type,u.password_hash,r.permissions::text
                FROM refresh_session s JOIN app_user u ON u.id=s.user_id JOIN role r ON r.id=u.role_id
                WHERE s.token_hash=? AND s.revoked_at IS NULL AND s.expires_at>now() AND u.status='ACTIVE'
                """, this::mapUser, hash);
        if (users.size() != 1) throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "登录已过期，请重新登录");
        jdbc.update("UPDATE refresh_session SET revoked_at=now() WHERE token_hash=?", hash);
        return issue(users.getFirst(), deviceId);
    }

    @Transactional
    public void logout(String refreshToken) {
        if (refreshToken != null && !refreshToken.isBlank()) jdbc.update("UPDATE refresh_session SET revoked_at=now() WHERE token_hash=? AND revoked_at IS NULL", sha256(refreshToken));
    }

    private Map<String, Object> issue(UserRow user, String deviceId) {
        List<UUID> stores = jdbc.query("SELECT store_id FROM user_store WHERE user_id=?", (rs, row) -> rs.getObject(1, UUID.class), user.id());
        MealPrincipal principal = new MealPrincipal(user.id(), user.tenantId(), user.name(), user.userType(), user.permissions(), stores);
        String refreshToken = randomToken();
        jdbc.update("INSERT INTO refresh_session(tenant_id,user_id,token_hash,expires_at,device_id) VALUES (?,?,?,?,?)",
                user.tenantId(), user.id(), sha256(refreshToken), java.sql.Timestamp.from(Instant.now().plus(refreshDays, ChronoUnit.DAYS)), deviceId == null ? "" : deviceId);
        return Map.of("accessToken", jwt.issue(principal), "refreshToken", refreshToken, "expiresIn", jwt.accessExpiresInSeconds(), "user", principal);
    }

    private UserRow mapUser(ResultSet rs, int row) throws java.sql.SQLException {
        try {
            return new UserRow(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), rs.getString("name"), rs.getString("user_type"),
                    rs.getString("password_hash"), json.readValue(rs.getString("permissions"), new TypeReference<>() {}));
        } catch (Exception exception) {
            throw new java.sql.SQLException("角色权限数据损坏", exception);
        }
    }

    private RegistrationScope mapRegistrationScope(ResultSet rs, int row) throws java.sql.SQLException {
        try {
            return new RegistrationScope(rs.getObject("tenant_id", UUID.class), rs.getObject("role_id", UUID.class),
                    json.readValue(rs.getString("permissions"), new TypeReference<>() {}));
        } catch (Exception exception) {
            throw new java.sql.SQLException("顾客角色权限数据损坏", exception);
        }
    }

    private String randomToken() {
        byte[] bytes = new byte[48];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String sha256(String value) {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }

    private String writeJson(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception exception) { throw new IllegalStateException("审计数据序列化失败", exception); }
    }

    private record UserRow(UUID id, UUID tenantId, String name, String userType, String passwordHash, List<String> permissions) {}
    private record RegistrationScope(UUID tenantId, UUID roleId, List<String> permissions) {}
}
