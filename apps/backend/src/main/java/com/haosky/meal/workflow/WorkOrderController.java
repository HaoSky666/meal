package com.haosky.meal.workflow;

import com.haosky.meal.security.MealPrincipal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/b/work-orders") @PreAuthorize("hasAuthority('PERM_WORK_ORDER_HANDLE')")
public class WorkOrderController {
    private final WorkOrderService service;
    public WorkOrderController(WorkOrderService service) { this.service = service; }
    @GetMapping List<Map<String, Object>> list(@AuthenticationPrincipal MealPrincipal principal, @RequestParam(required=false) String status) { return service.mine(principal, status); }
    @GetMapping("/sync") Map<String, Object> sync(@AuthenticationPrincipal MealPrincipal principal, @RequestParam(defaultValue="0") long cursor) { return service.sync(principal, cursor); }
    @GetMapping("/{id}") Map<String, Object> detail(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id) { return service.detail(principal, id); }
    @PostMapping("/{id}/accept") Map<String, Object> accept(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody Action action) { return service.accept(principal, id, action.version()); }
    @PostMapping("/{id}/complete") Map<String, Object> complete(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody Action action) { return service.complete(principal, id, action.version()); }
    @PostMapping("/{id}/report-exception") Map<String, Object> exception(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody Action action) { return service.exception(principal, id, action.version(), action.reason() == null ? "未填写异常原因" : action.reason()); }
    public record Action(int version, String reason) {}
}
