package com.haosky.meal.order;

import com.haosky.meal.security.MealPrincipal;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController @RequestMapping("/api/c/orders") @PreAuthorize("hasAuthority('PERM_ORDER_CREATE')")
public class OrderController {
    private final OrderService orders;
    public OrderController(OrderService orders) { this.orders = orders; }
    @PostMapping Map<String, Object> create(@AuthenticationPrincipal MealPrincipal principal, @Valid @RequestBody OrderService.CreateOrder request, @RequestHeader("Idempotency-Key") String key) { return orders.create(principal, request, key); }
    @GetMapping List<Map<String, Object>> mine(@AuthenticationPrincipal MealPrincipal principal) { return orders.mine(principal); }
    @GetMapping("/{id}") Map<String, Object> detail(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id) { return orders.detail(principal, id); }
    @PostMapping("/{id}/cancel") Map<String, Object> cancel(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody CancelRequest request) { return orders.cancel(principal, id, request.reason() == null ? "顾客取消" : request.reason()); }
    public record CancelRequest(String reason) {}
}
