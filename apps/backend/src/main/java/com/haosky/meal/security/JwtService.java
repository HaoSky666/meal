package com.haosky.meal.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class JwtService {
    private final SecretKey key;
    private final long accessMinutes;

    public JwtService(@Value("${meal.jwt-secret}") String secret, @Value("${meal.access-token-minutes}") long accessMinutes) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.accessMinutes = accessMinutes;
    }

    public String issue(MealPrincipal principal) {
        Instant now = Instant.now();
        return Jwts.builder().subject(principal.userId().toString()).issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(accessMinutes, ChronoUnit.MINUTES)))
                .claim("tenantId", principal.tenantId().toString()).claim("name", principal.name())
                .claim("userType", principal.userType()).claim("permissions", principal.permissions())
                .claim("storeIds", principal.storeIds().stream().map(UUID::toString).toList())
                .signWith(key).compact();
    }

    public MealPrincipal parse(String token) {
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        List<String> permissions = claims.get("permissions", List.class);
        List<String> stores = claims.get("storeIds", List.class);
        return new MealPrincipal(UUID.fromString(claims.getSubject()), UUID.fromString(claims.get("tenantId", String.class)),
                claims.get("name", String.class), claims.get("userType", String.class), permissions,
                stores.stream().map(UUID::fromString).toList());
    }

    public long accessExpiresInSeconds() { return accessMinutes * 60; }
}
