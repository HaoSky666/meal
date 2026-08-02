package com.haosky.meal.catalog;

import com.haosky.meal.common.ApiException;
import com.haosky.meal.security.MealPrincipal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/dishes")
public class RecipeImportController {
    private final JdbcTemplate jdbc;
    private final RecipeImportService importer;

    public RecipeImportController(JdbcTemplate jdbc, RecipeImportService importer) {
        this.jdbc = jdbc;
        this.importer = importer;
    }

    @PostMapping("/{id}/recipe-import")
    @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')")
    RecipeImportService.ImportResult importRecipe(@PathVariable UUID id, @AuthenticationPrincipal MealPrincipal principal, @RequestBody ImportRequest request) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM dish WHERE id=? AND tenant_id=? AND status<>'DELETED'", Integer.class, id, principal.tenantId());
        if (count == null || count != 1) throw new ApiException(HttpStatus.NOT_FOUND, "DISH_NOT_FOUND", "菜品不存在");
        return importer.importRecipe(request.url());
    }

    public record ImportRequest(String url) {}
}
