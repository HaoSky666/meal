package com.haosky.meal.admin;

import com.haosky.meal.security.MealPrincipal;
import com.haosky.meal.workflow.WorkOrderService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/work-orders")
@PreAuthorize("hasAuthority('PERM_WORK_ORDER_HANDLE')")
public class AdminWorkOrderController {
    private final WorkOrderService service;

    public AdminWorkOrderController(WorkOrderService service) { this.service = service; }

    @GetMapping
    List<Map<String, Object>> list(@AuthenticationPrincipal MealPrincipal principal,
                                   @RequestParam(required = false) String status,
                                   @RequestParam(required = false) UUID storeId) {
        return service.managed(principal, status, storeId);
    }

    @GetMapping("/{id}")
    Map<String, Object> detail(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id) {
        return service.managedDetail(principal, id);
    }

    @PostMapping("/{id}/accept")
    Map<String, Object> accept(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody Action action) {
        return service.managedAccept(principal, id, action.version());
    }

    @PostMapping("/{id}/complete")
    Map<String, Object> complete(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody Action action) {
        return service.managedComplete(principal, id, action.version());
    }

    public record Action(int version) {}
}
