package com.haosky.meal.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class RateLimitInterceptor implements HandlerInterceptor {
    private final StringRedisTemplate redis;
    public RateLimitInterceptor(StringRedisTemplate redis) { this.redis = redis; }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!"POST".equals(request.getMethod()) && !"PUT".equals(request.getMethod())) return true;
        String identity = request.getUserPrincipal() == null ? request.getRemoteAddr() : request.getUserPrincipal().getName();
        String key = "rate:" + identity + ":" + request.getRequestURI() + ":" + (System.currentTimeMillis() / 60_000);
        try {
            Long count = redis.opsForValue().increment(key);
            if (count != null && count == 1) redis.expire(key, Duration.ofMinutes(2));
            if (count != null && count > 120) {
                response.setStatus(429); response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write("{\"code\":\"RATE_LIMITED\",\"message\":\"请求过于频繁，请稍后再试\"}");
                return false;
            }
        } catch (RuntimeException ignored) {
            // Redis 短暂不可用时不阻断核心订单链路，监控会报告连接异常。
        }
        return true;
    }
}
