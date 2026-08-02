package com.haosky.meal.catalog;

import com.haosky.meal.security.MealPrincipal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CatalogController {
    private final CatalogQueryService catalog;
    public CatalogController(CatalogQueryService catalog) { this.catalog = catalog; }

    @GetMapping("/api/c/stores")
    @PreAuthorize("hasAuthority('PERM_ORDER_CREATE')")
    List<Map<String, Object>> stores(@AuthenticationPrincipal MealPrincipal principal) { return catalog.stores(principal.tenantId()).stream().filter(item -> "OPEN".equals(item.get("status"))).toList(); }

    @GetMapping("/api/c/stores/{storeId}/menu")
    @PreAuthorize("hasAuthority('PERM_ORDER_CREATE')")
    List<Map<String, Object>> menu(@PathVariable UUID storeId, @AuthenticationPrincipal MealPrincipal principal) { return catalog.menu(principal.tenantId(), storeId, true); }

    @GetMapping("/api/admin/stores")
    @PreAuthorize("hasAuthority('PERM_STORE_MANAGE')")
    List<Map<String, Object>> adminStores(@AuthenticationPrincipal MealPrincipal principal) { return catalog.stores(principal.tenantId()); }

    @GetMapping("/api/admin/categories")
    @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')")
    List<Map<String, Object>> categories(@AuthenticationPrincipal MealPrincipal principal) { return catalog.categories(principal.tenantId()); }

    @GetMapping({"/api/admin/stores/{storeId}/menu", "/api/b/stores/{storeId}/menu"})
    @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')")
    List<Map<String, Object>> adminMenu(@PathVariable UUID storeId, @AuthenticationPrincipal MealPrincipal principal) { return catalog.menu(principal.tenantId(), storeId, true); }

    @GetMapping({"/api/admin/dishes/{dishId}/recipe", "/api/b/dishes/{dishId}/recipe"})
    @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')")
    List<Map<String, Object>> recipe(@PathVariable UUID dishId, @AuthenticationPrincipal MealPrincipal principal) { return catalog.recipe(principal.tenantId(), dishId); }

    @GetMapping({"/api/admin/dishes/{dishId}/recipe-content", "/api/b/dishes/{dishId}/recipe-content"})
    @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')")
    Map<String, Object> recipeContent(@PathVariable UUID dishId, @AuthenticationPrincipal MealPrincipal principal) { return catalog.recipeContent(principal.tenantId(), dishId); }
}
