package com.haosky.meal.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haosky.meal.common.ApiException;
import com.haosky.meal.security.MealPrincipal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/admin")
public class AdminCommandController {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final PasswordEncoder passwords;
    public AdminCommandController(JdbcTemplate jdbc, ObjectMapper json, PasswordEncoder passwords) { this.jdbc = jdbc; this.json = json; this.passwords = passwords; }

    @PostMapping("/stores") @PreAuthorize("hasAuthority('PERM_STORE_MANAGE')")
    Map<String, Object> createStore(@AuthenticationPrincipal MealPrincipal principal, @RequestBody StoreRequest request) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO store(id,tenant_id,name,status,business_hours,contact,pickup_note,timezone) VALUES (?,?,?,?,CAST(? AS jsonb),?,?,?)", id, principal.tenantId(), required(request.name(), "店铺名称不能为空"), request.status(), toJson(request.businessHours()), request.contact(), request.pickupNote(), request.timezone());
        audit(principal, "STORE_CREATE", "STORE", id, request);
        return jdbc.queryForMap("SELECT * FROM store WHERE id=?", id);
    }

    @PutMapping("/stores/{id}") @PreAuthorize("hasAuthority('PERM_STORE_MANAGE')")
    Map<String, Object> updateStore(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody StoreRequest request) {
        int changed = jdbc.update("UPDATE store SET name=?,status=?,business_hours=CAST(? AS jsonb),contact=?,pickup_note=?,timezone=? WHERE id=? AND tenant_id=?", required(request.name(), "店铺名称不能为空"), request.status(), toJson(request.businessHours()), request.contact(), request.pickupNote(), request.timezone(), id, principal.tenantId());
        exists(changed, "店铺不存在"); audit(principal, "STORE_UPDATE", "STORE", id, request); return jdbc.queryForMap("SELECT * FROM store WHERE id=?", id);
    }

    @DeleteMapping("/stores/{id}") @PreAuthorize("hasAuthority('PERM_STORE_MANAGE')")
    Map<String, Object> deleteStore(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id) {
        int changed = jdbc.update("UPDATE store SET status='DELETED' WHERE id=? AND tenant_id=? AND status<>'DELETED'", id, principal.tenantId());
        exists(changed, "店铺不存在"); audit(principal, "STORE_DELETE", "STORE", id, Map.of("status", "DELETED")); return Map.of("deleted", true);
    }

    @PostMapping("/categories") @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')")
    Map<String, Object> createCategory(@AuthenticationPrincipal MealPrincipal principal, @RequestBody CategoryRequest request) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO dish_category(id,tenant_id,name,sort_no,display_periods,status) VALUES (?,?,?,?,CAST(? AS jsonb),?)", id, principal.tenantId(), required(request.name(), "分类名称不能为空"), request.sortNo(), toJson(request.displayPeriods()), request.status());
        audit(principal, "CATEGORY_CREATE", "CATEGORY", id, request); return jdbc.queryForMap("SELECT * FROM dish_category WHERE id=?", id);
    }

    @PutMapping("/categories/{id}") @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')")
    Map<String, Object> updateCategory(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody CategoryRequest request) {
        int changed = jdbc.update("UPDATE dish_category SET name=?,sort_no=?,display_periods=CAST(? AS jsonb),status=? WHERE id=? AND tenant_id=?", required(request.name(), "分类名称不能为空"), request.sortNo(), toJson(request.displayPeriods()), request.status(), id, principal.tenantId());
        exists(changed, "分类不存在"); audit(principal, "CATEGORY_UPDATE", "CATEGORY", id, request); return jdbc.queryForMap("SELECT * FROM dish_category WHERE id=?", id);
    }

    @DeleteMapping("/categories/{id}") @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')")
    Map<String, Object> deleteCategory(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id) {
        int changed = jdbc.update("UPDATE dish_category SET status='DELETED' WHERE id=? AND tenant_id=? AND status<>'DELETED'", id, principal.tenantId());
        exists(changed, "分类不存在"); jdbc.update("UPDATE dish SET status='DELETED',updated_at=now() WHERE category_id=? AND tenant_id=?", id, principal.tenantId());
        audit(principal, "CATEGORY_DELETE", "CATEGORY", id, Map.of("status", "DELETED")); return Map.of("deleted", true);
    }

    @PostMapping("/handling-groups") @PreAuthorize("hasAuthority('PERM_USER_MANAGE')") @Transactional
    Map<String, Object> createGroup(@AuthenticationPrincipal MealPrincipal principal, @RequestBody GroupRequest request) {
        UUID id = UUID.randomUUID();
        validateGroupMembers(principal, request.storeId(), request.memberIds());
        jdbc.update("INSERT INTO handling_group(id,tenant_id,store_id,name,terminal_types) VALUES (?,?,?,?,CAST(? AS jsonb))", id, principal.tenantId(), request.storeId(), required(request.name(), "处理组名称不能为空"), toJson(request.terminalTypes()));
        request.memberIds().forEach(member -> jdbc.update("INSERT INTO group_member(group_id,user_id) VALUES (?,?)", id, member));
        audit(principal, "GROUP_CREATE", "HANDLING_GROUP", id, request); return jdbc.queryForMap("SELECT * FROM handling_group WHERE id=?", id);
    }

    @PutMapping("/handling-groups/{id}") @PreAuthorize("hasAuthority('PERM_USER_MANAGE')") @Transactional
    Map<String, Object> updateGroup(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody GroupRequest request) {
        List<UUID> stores = jdbc.query("SELECT store_id FROM handling_group WHERE id=? AND tenant_id=? AND status<>'DELETED'", (rs, row) -> rs.getObject(1, UUID.class), id, principal.tenantId());
        if (stores.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "处理组不存在");
        UUID storeId = stores.getFirst();
        validateGroupMembers(principal, storeId, request.memberIds());
        int changed = jdbc.update("UPDATE handling_group SET name=?,terminal_types=CAST(? AS jsonb) WHERE id=? AND tenant_id=?", required(request.name(), "处理组名称不能为空"), toJson(request.terminalTypes()), id, principal.tenantId());
        exists(changed, "处理组不存在"); jdbc.update("DELETE FROM group_member WHERE group_id=?", id); request.memberIds().forEach(member -> jdbc.update("INSERT INTO group_member(group_id,user_id) VALUES (?,?)", id, member));
        audit(principal, "GROUP_UPDATE", "HANDLING_GROUP", id, request); return jdbc.queryForMap("SELECT * FROM handling_group WHERE id=?", id);
    }

    @DeleteMapping("/handling-groups/{id}") @PreAuthorize("hasAuthority('PERM_USER_MANAGE')") @Transactional
    Map<String, Object> deleteGroup(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id) {
        Integer references = jdbc.queryForObject("SELECT count(*) FROM workflow w JOIN workflow_version wv ON wv.workflow_id=w.id AND wv.version_no=w.current_version WHERE w.tenant_id=? AND w.status='PUBLISHED' AND wv.rules->>'groupId'=?", Integer.class, principal.tenantId(), id.toString());
        if (references != null && references > 0) throw new ApiException(HttpStatus.CONFLICT, "GROUP_IN_USE", "处理组仍被已发布规则使用，请先删除或调整相关规则");
        int changed = jdbc.update("UPDATE handling_group SET status='DELETED' WHERE id=? AND tenant_id=? AND status<>'DELETED'", id, principal.tenantId());
        exists(changed, "处理组不存在"); jdbc.update("DELETE FROM group_member WHERE group_id=?", id);
        audit(principal, "GROUP_DELETE", "HANDLING_GROUP", id, Map.of("status", "DELETED")); return Map.of("deleted", true);
    }

    @PostMapping("/users") @PreAuthorize("hasAuthority('PERM_USER_MANAGE')") @Transactional
    Map<String, Object> createUser(@AuthenticationPrincipal MealPrincipal principal, @RequestBody UserRequest request) {
        Integer role = jdbc.queryForObject("SELECT count(*) FROM role WHERE id=? AND tenant_id=?", Integer.class, request.roleId(), principal.tenantId());
        if (role == null || role == 0) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ROLE", "角色不存在");
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user(id,tenant_id,account,mobile,name,password_hash,user_type,role_id,status) VALUES (?,?,?,?,?,?,?,?,?)", id, principal.tenantId(), required(request.account(), "账号不能为空"), request.mobile(), required(request.name(), "姓名不能为空"), passwords.encode(request.password()), request.userType(), request.roleId(), request.status());
        request.storeIds().forEach(store -> jdbc.update("INSERT INTO user_store(user_id,store_id) VALUES (?,?)", id, store));
        request.groupIds().forEach(group -> jdbc.update("INSERT INTO group_member(group_id,user_id) VALUES (?,?)", group, id));
        audit(principal, "USER_CREATE", "USER", id, Map.of("account", request.account(), "name", request.name())); return jdbc.queryForMap("SELECT id,account,name,user_type,status FROM app_user WHERE id=?", id);
    }

    @PutMapping("/users/{id}") @PreAuthorize("hasAuthority('PERM_USER_MANAGE')") @Transactional
    Map<String, Object> updateUser(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody UserRequest request) {
        int changed = jdbc.update("UPDATE app_user SET mobile=?,name=?,role_id=?,status=?,updated_at=now() WHERE id=? AND tenant_id=?", request.mobile(), required(request.name(), "姓名不能为空"), request.roleId(), request.status(), id, principal.tenantId());
        exists(changed, "用户不存在"); jdbc.update("DELETE FROM user_store WHERE user_id=?", id); jdbc.update("DELETE FROM group_member WHERE user_id=?", id);
        request.storeIds().forEach(store -> jdbc.update("INSERT INTO user_store(user_id,store_id) VALUES (?,?)", id, store)); request.groupIds().forEach(group -> jdbc.update("INSERT INTO group_member(group_id,user_id) VALUES (?,?)", group, id));
        if ("DISABLED".equals(request.status())) jdbc.update("UPDATE refresh_session SET revoked_at=now() WHERE user_id=? AND revoked_at IS NULL", id);
        audit(principal, "USER_UPDATE", "USER", id, Map.of("name", request.name(), "status", request.status())); return jdbc.queryForMap("SELECT id,account,name,user_type,status FROM app_user WHERE id=?", id);
    }

    @DeleteMapping("/users/{id}") @PreAuthorize("hasAuthority('PERM_USER_MANAGE')") @Transactional
    Map<String, Object> deleteUser(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id) {
        if (principal.userId().equals(id)) throw new ApiException(HttpStatus.CONFLICT, "CANNOT_DELETE_SELF", "不能删除当前登录账号");
        Integer references = jdbc.queryForObject("SELECT count(*) FROM workflow w JOIN workflow_version wv ON wv.workflow_id=w.id AND wv.version_no=w.current_version WHERE w.tenant_id=? AND w.status='PUBLISHED' AND wv.rules->'candidateUserIds' @> CAST(? AS jsonb)", Integer.class, principal.tenantId(), "[\"" + id + "\"]");
        if (references != null && references > 0) throw new ApiException(HttpStatus.CONFLICT, "USER_IN_USE", "用户仍是已发布规则的候选接单人，请先调整相关规则");
        int changed = jdbc.update("UPDATE app_user SET status='DELETED',updated_at=now() WHERE id=? AND tenant_id=? AND status<>'DELETED'", id, principal.tenantId());
        exists(changed, "用户不存在"); jdbc.update("DELETE FROM user_store WHERE user_id=?", id); jdbc.update("DELETE FROM group_member WHERE user_id=?", id);
        jdbc.update("UPDATE refresh_session SET revoked_at=now() WHERE user_id=? AND revoked_at IS NULL", id); jdbc.update("UPDATE device SET status='DISABLED' WHERE user_id=?", id);
        audit(principal, "USER_DELETE", "USER", id, Map.of("status", "DELETED")); return Map.of("deleted", true);
    }

    @PostMapping("/users/{id}/reset-password") @PreAuthorize("hasAuthority('PERM_USER_MANAGE')") @Transactional
    Map<String, Object> resetUserPassword(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody ResetPasswordRequest request) {
        String password = request.password();
        if (password == null || password.length() < 8 || password.length() > 64 || !password.matches("^(?=.*[A-Za-z])(?=.*[0-9]).+$"))
            throw new ApiException(HttpStatus.BAD_REQUEST, "WEAK_PASSWORD", "密码长度必须为8至64位且同时包含字母和数字");
        int changed = jdbc.update("UPDATE app_user SET password_hash=?,updated_at=now() WHERE id=? AND tenant_id=? AND status<>'DELETED'", passwords.encode(password), id, principal.tenantId());
        exists(changed, "用户不存在");
        jdbc.update("UPDATE refresh_session SET revoked_at=now() WHERE user_id=? AND revoked_at IS NULL", id);
        audit(principal, "USER_RESET_PASSWORD", "USER", id, Map.of("passwordReset", true));
        return Map.of("reset", true);
    }

    @PostMapping("/dishes") @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')") @Transactional
    Map<String, Object> createDish(@AuthenticationPrincipal MealPrincipal principal, @RequestBody DishRequest request) {
        UUID dishId = UUID.randomUUID(); UUID skuId = UUID.randomUUID();
        jdbc.update("INSERT INTO dish(id,tenant_id,category_id,name,description,image_url,status) VALUES (?,?,?,?,?,?,?)", dishId, principal.tenantId(), request.categoryId(), required(request.name(), "菜品名称不能为空"), request.description(), request.imageUrl(), request.status());
        jdbc.update("INSERT INTO dish_sku(id,tenant_id,dish_id,name,spec,price,status) VALUES (?,?,?,?,CAST(? AS jsonb),?,?)", skuId, principal.tenantId(), dishId, required(request.skuName(), "规格名称不能为空"), toJson(request.spec()), request.price(), "ACTIVE");
        jdbc.update("INSERT INTO store_dish(store_id,dish_id,sale_status,inventory_status) VALUES (?,?,?,?)", request.storeId(), dishId, "ON_SALE", "AVAILABLE");
        publishRecipe(principal, dishId, request.steps()); audit(principal, "DISH_CREATE", "DISH", dishId, request); return Map.of("id", dishId, "skuId", skuId);
    }

    @PostMapping("/dishes/{id}/sale-status") @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')")
    Map<String, Object> saleStatus(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody SaleRequest request) {
        int changed = jdbc.update("UPDATE store_dish SET sale_status=?,inventory_status=? WHERE store_id=? AND dish_id=?", request.saleStatus(), request.inventoryStatus(), request.storeId(), id);
        exists(changed, "门店菜品不存在"); audit(principal, "DISH_SALE_STATUS", "DISH", id, request); event(principal, id, "CATALOG_CHANGED", request); return Map.of("updated", true);
    }

    @PutMapping("/dishes/{id}") @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')") @Transactional
    Map<String, Object> updateDish(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody DishRequest request) {
        int dishChanged = jdbc.update("UPDATE dish SET category_id=?,name=?,description=?,image_url=?,status=?,updated_at=now() WHERE id=? AND tenant_id=?",
                request.categoryId(), required(request.name(), "菜品名称不能为空"), request.description(), request.imageUrl(), request.status(), id, principal.tenantId());
        exists(dishChanged, "菜品不存在");
        int skuChanged = jdbc.update("UPDATE dish_sku SET name=?,spec=CAST(? AS jsonb),price=? WHERE dish_id=? AND tenant_id=? AND status='ACTIVE'",
                required(request.skuName(), "规格名称不能为空"), toJson(request.spec()), request.price(), id, principal.tenantId());
        exists(skuChanged, "菜品规格不存在");
        int storeChanged = jdbc.update("UPDATE store_dish SET price_override=NULL WHERE store_id=? AND dish_id=?", request.storeId(), id);
        exists(storeChanged, "门店菜品不存在");
        audit(principal, "DISH_UPDATE", "DISH", id, request);
        event(principal, id, "CATALOG_CHANGED", Map.of("dishId", id, "storeId", request.storeId()));
        return Map.of("id", id, "updated", true);
    }

    @DeleteMapping("/dishes/{id}") @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')")
    Map<String, Object> deleteDish(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id) {
        int changed = jdbc.update("UPDATE dish SET status='DELETED',updated_at=now() WHERE id=? AND tenant_id=? AND status<>'DELETED'", id, principal.tenantId());
        exists(changed, "菜品不存在"); jdbc.update("UPDATE store_dish SET sale_status='OFF_SALE',inventory_status='SOLD_OUT' WHERE dish_id=?", id);
        audit(principal, "DISH_DELETE", "DISH", id, Map.of("status", "DELETED")); event(principal, id, "CATALOG_CHANGED", Map.of("dishId", id, "deleted", true)); return Map.of("deleted", true);
    }

    @PutMapping("/dishes/{id}/recipe-draft") @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')")
    Map<String, Object> saveDraft(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody RecipeRequest request) {
        jdbc.update("INSERT INTO recipe_draft(tenant_id,dish_id,description,tips,ingredients,steps,updated_by) VALUES (?,?,?, ?,CAST(? AS jsonb),CAST(? AS jsonb),?) ON CONFLICT(tenant_id,dish_id) DO UPDATE SET description=excluded.description,tips=excluded.tips,ingredients=excluded.ingredients,steps=excluded.steps,updated_by=excluded.updated_by,updated_at=now()", principal.tenantId(), id, request.description(), request.tips(), toJson(request.ingredients()), toJson(request.steps()), principal.userId());
        audit(principal, "RECIPE_DRAFT_SAVE", "DISH", id, Map.of("stepCount", request.steps().size(), "ingredientCount", request.ingredients().size())); return Map.of("dishId", id, "description", request.description(), "tips", request.tips(), "ingredients", request.ingredients(), "steps", request.steps());
    }

    @PostMapping("/dishes/{id}/recipe-publish") @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')") @Transactional
    Map<String, Object> publishDraft(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody(required=false) RecipePublishRequest request) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT description,tips,ingredients::text,steps::text FROM recipe_draft WHERE tenant_id=? AND dish_id=?", principal.tenantId(), id);
        if (rows.isEmpty()) throw new ApiException(HttpStatus.CONFLICT, "NO_DRAFT", "没有待发布的制作步骤草稿");
        List<RecipeStepRequest> steps = readSteps((String) rows.getFirst().get("steps"));
        List<IngredientRequest> ingredients = readIngredients((String) rows.getFirst().get("ingredients"));
        int version = publishRecipe(principal, id, (String) rows.getFirst().get("description"), (String) rows.getFirst().get("tips"), ingredients, steps); jdbc.update("DELETE FROM recipe_draft WHERE tenant_id=? AND dish_id=?", principal.tenantId(), id);
        String coverImageUrl = request == null ? "" : request.coverImageUrl();
        if (!coverImageUrl.isBlank()) {
            if (!coverImageUrl.startsWith("/api/assets/catalog/")) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_COVER_IMAGE", "菜谱封面必须使用系统已保存的图片");
            int changed = jdbc.update("UPDATE dish SET image_url=?,updated_at=now() WHERE id=? AND tenant_id=? AND status<>'DELETED'", coverImageUrl, id, principal.tenantId());
            exists(changed, "菜品不存在");
        }
        audit(principal, "RECIPE_PUBLISH", "DISH", id, Map.of("version", version, "coverUpdated", !coverImageUrl.isBlank())); event(principal, id, "RECIPE_PUBLISHED", Map.of("dishId", id, "version", version)); return Map.of("dishId", id, "version", version, "coverImageUrl", coverImageUrl);
    }

    @PostMapping("/workflows") @PreAuthorize("hasAuthority('PERM_WORKFLOW_MANAGE')") @Transactional
    Map<String, Object> createWorkflow(@AuthenticationPrincipal MealPrincipal principal, @RequestBody WorkflowRequest request) {
        UUID id = UUID.randomUUID(); jdbc.update("INSERT INTO workflow(id,tenant_id,store_id,name,status,current_version) VALUES (?,?,?,?,?,1)", id, principal.tenantId(), request.storeId(), required(request.name(), "规则名称不能为空"), "PUBLISHED");
        publishWorkflow(principal, id, 1, request); audit(principal, "WORKFLOW_CREATE_PUBLISH", "WORKFLOW", id, request); return Map.of("id", id, "version", 1);
    }

    @PutMapping("/workflows/{id}") @PreAuthorize("hasAuthority('PERM_WORKFLOW_MANAGE')") @Transactional
    Map<String, Object> publishWorkflowVersion(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody WorkflowRequest request) {
        Integer version = jdbc.queryForObject("SELECT current_version+1 FROM workflow WHERE id=? AND tenant_id=? FOR UPDATE", Integer.class, id, principal.tenantId());
        if (version == null) throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "工作流不存在"); jdbc.update("UPDATE workflow SET name=?,status='PUBLISHED',current_version=? WHERE id=?", request.name(), version, id); publishWorkflow(principal, id, version, request); audit(principal, "WORKFLOW_PUBLISH", "WORKFLOW", id, request); return Map.of("id", id, "version", version);
    }

    @DeleteMapping("/workflows/{id}") @PreAuthorize("hasAuthority('PERM_WORKFLOW_MANAGE')")
    Map<String, Object> deleteWorkflow(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id) {
        int changed = jdbc.update("UPDATE workflow SET status='DELETED' WHERE id=? AND tenant_id=? AND status<>'DELETED'", id, principal.tenantId());
        exists(changed, "工作流不存在"); audit(principal, "WORKFLOW_DELETE", "WORKFLOW", id, Map.of("status", "DELETED")); event(principal, id, "WORKFLOW_DELETED", Map.of("workflowId", id)); return Map.of("deleted", true);
    }

    @PostMapping("/outbox/{id}/retry") @PreAuthorize("hasAuthority('PERM_MONITOR_VIEW')")
    Map<String, Object> retry(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id) {
        int changed = jdbc.update("UPDATE outbox_event SET status='RETRY',next_retry_at=now() WHERE id=? AND tenant_id=? AND status IN ('RETRY','DEAD')", id, principal.tenantId()); exists(changed, "事件当前不能重试"); return Map.of("retried", true);
    }

    private int publishRecipe(MealPrincipal principal, UUID dishId, List<RecipeStepRequest> steps) {
        return publishRecipe(principal, dishId, "", "", List.of(), steps);
    }

    private int publishRecipe(MealPrincipal principal, UUID dishId, String description, String tips, List<IngredientRequest> ingredients, List<RecipeStepRequest> steps) {
        if (steps == null || steps.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "RECIPE_REQUIRED", "至少需要一个制作步骤");
        Integer current = jdbc.queryForObject("SELECT COALESCE(max(version_no),0) FROM recipe_version WHERE dish_id=?", Integer.class, dishId); int version = (current == null ? 0 : current) + 1; UUID versionId = UUID.randomUUID();
        jdbc.update("INSERT INTO recipe_version(id,tenant_id,dish_id,version_no,status,description,tips,ingredients,published_at,created_by) VALUES (?,?,?,?,?,?,?,CAST(? AS jsonb),now(),?)", versionId, principal.tenantId(), dishId, version, "PUBLISHED", description == null ? "" : description, tips == null ? "" : tips, toJson(ingredients == null ? List.of() : ingredients), principal.userId());
        for (int i=0;i<steps.size();i++) { RecipeStepRequest step=steps.get(i); jdbc.update("INSERT INTO recipe_step(tenant_id,recipe_version_id,step_no,title,instruction,duration_seconds,media_url) VALUES (?,?,?,?,?,?,?)", principal.tenantId(), versionId, i+1, required(step.title(), "步骤名称不能为空"), required(step.instruction(), "步骤说明不能为空"), step.durationSeconds(), step.mediaUrl()); }
        return version;
    }
    private void publishWorkflow(MealPrincipal principal, UUID workflowId, int version, WorkflowRequest request) {
        validateWorkflow(principal, request);
        Map<String, Object> rules = Map.of("categoryId", request.categoryId() == null ? "" : request.categoryId().toString(), "default", request.isDefault(), "orderTypes", request.orderTypes(), "minAmount", request.minAmount(), "maxAmount", request.maxAmount(), "groupId", request.groupId().toString(), "candidateUserIds", request.candidateUserIds());
        jdbc.update("INSERT INTO workflow_version(tenant_id,workflow_id,version_no,priority,rules,status,effective_at,published_at,created_by) VALUES (?,?,?,?,CAST(? AS jsonb),'PUBLISHED',now(),now(),?)", principal.tenantId(), workflowId, version, request.priority(), toJson(rules), principal.userId()); event(principal, workflowId, "WORKFLOW_PUBLISHED", Map.of("workflowId", workflowId, "version", version));
    }
    private void validateWorkflow(MealPrincipal principal, WorkflowRequest request) {
        if (request.storeId() == null || request.groupId() == null) throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "门店和处理组不能为空");
        Integer groupCount = jdbc.queryForObject("SELECT count(*) FROM handling_group WHERE id=? AND tenant_id=? AND store_id=?", Integer.class, request.groupId(), principal.tenantId(), request.storeId());
        if (groupCount == null || groupCount == 0) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_GROUP", "处理组不属于所选门店");
        if (request.categoryId() == null && !request.isDefault()) throw new ApiException(HttpStatus.BAD_REQUEST, "ROUTE_CONDITION_REQUIRED", "请选择适用分类，或将规则设为默认兜底规则");
        if (request.categoryId() != null) {
            Integer categoryCount = jdbc.queryForObject("SELECT count(*) FROM dish_category WHERE id=? AND tenant_id=? AND status='ACTIVE'", Integer.class, request.categoryId(), principal.tenantId());
            if (categoryCount == null || categoryCount == 0) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CATEGORY", "菜品分类不存在或已停用");
        }
        if (request.candidateUserIds().isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "CANDIDATE_REQUIRED", "至少需要一名候选接单人");
        for (UUID candidateId : request.candidateUserIds()) {
            Integer memberCount = jdbc.queryForObject("""
                    SELECT count(*) FROM group_member gm JOIN app_user u ON u.id=gm.user_id
                    WHERE gm.group_id=? AND u.id=? AND u.tenant_id=? AND u.user_type='MERCHANT' AND u.status='ACTIVE'
                    """, Integer.class, request.groupId(), candidateId, principal.tenantId());
            if (memberCount == null || memberCount == 0) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CANDIDATE", "候选接单人不是该处理组的启用商家成员");
        }
    }
    private void validateGroupMembers(MealPrincipal principal, UUID storeId, List<UUID> memberIds) {
        if (storeId == null) throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "门店不能为空");
        for (UUID memberId : memberIds) {
            Integer memberCount = jdbc.queryForObject("""
                    SELECT count(*) FROM app_user u JOIN user_store us ON us.user_id=u.id
                    WHERE u.id=? AND u.tenant_id=? AND u.user_type='MERCHANT' AND u.status='ACTIVE' AND us.store_id=?
                    """, Integer.class, memberId, principal.tenantId(), storeId);
            if (memberCount == null || memberCount == 0) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_GROUP_MEMBER", "组内成员必须是已授权当前门店的启用商家用户");
        }
    }
    private List<RecipeStepRequest> readSteps(String value) { try { return json.readerForListOf(RecipeStepRequest.class).readValue(value); } catch (Exception exception) { throw new IllegalStateException(exception); } }
    private List<IngredientRequest> readIngredients(String value) { try { return json.readerForListOf(IngredientRequest.class).readValue(value); } catch (Exception exception) { throw new IllegalStateException(exception); } }
    private void event(MealPrincipal principal, UUID target, String type, Object data) { jdbc.update("INSERT INTO outbox_event(tenant_id,aggregate_id,event_type,payload,status) VALUES (?,?,?,CAST(? AS jsonb),'PENDING')", principal.tenantId(), target, type, toJson(data)); }
    private void audit(MealPrincipal principal, String action, String type, UUID target, Object data) { jdbc.update("INSERT INTO audit_log(tenant_id,operator_id,action,target_type,target_id,after_data) VALUES (?,?,?,?,?,CAST(? AS jsonb))", principal.tenantId(), principal.userId(), action, type, target.toString(), toJson(data)); }
    private String required(String value, String message) { if (value == null || value.isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message); return value.trim(); }
    private void exists(int changed, String message) { if (changed == 0) throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", message); }
    private String toJson(Object value) { try { return json.writeValueAsString(value == null ? Map.of() : value); } catch (Exception exception) { throw new IllegalStateException(exception); } }

    public record StoreRequest(String name, String status, Map<String,String> businessHours, String contact, String pickupNote, String timezone) { public StoreRequest { status=status==null?"OPEN":status; businessHours=businessHours==null?Map.of("start","06:00","end","23:00"):businessHours; contact=contact==null?"":contact; pickupNote=pickupNote==null?"":pickupNote; timezone=timezone==null?"Asia/Shanghai":timezone; } }
    public record CategoryRequest(String name, int sortNo, List<Map<String,String>> displayPeriods, String status) { public CategoryRequest { displayPeriods=displayPeriods==null?List.of():displayPeriods; status=status==null?"ACTIVE":status; } }
    public record GroupRequest(UUID storeId, String name, List<String> terminalTypes, List<UUID> memberIds) { public GroupRequest { terminalTypes=terminalTypes==null?List.of("ANDROID_B","PC"):terminalTypes; memberIds=memberIds==null?List.of():memberIds; } }
    public record UserRequest(String account, String mobile, String name, String password, String userType, UUID roleId, String status, List<UUID> storeIds, List<UUID> groupIds) { public UserRequest { password=password==null?"ChangeMe123":password; userType=userType==null?"MERCHANT":userType; status=status==null?"ACTIVE":status; storeIds=storeIds==null?List.of():storeIds; groupIds=groupIds==null?List.of():groupIds; } }
    public record ResetPasswordRequest(String password) {}
    public record DishRequest(UUID storeId, UUID categoryId, String name, String description, String imageUrl, String status, String skuName, Map<String,String> spec, int price, List<RecipeStepRequest> steps) { public DishRequest { description=description==null?"":description; imageUrl=imageUrl==null?"":imageUrl; status=status==null?"ON_SALE":status; spec=spec==null?Map.of():spec; } }
    public record RecipeStepRequest(String title, String instruction, int durationSeconds, String mediaUrl) { public RecipeStepRequest { mediaUrl=mediaUrl==null?"":mediaUrl; } }
    public record IngredientRequest(String name, String amount) { public IngredientRequest { name=name==null?"":name; amount=amount==null?"":amount; } }
    public record RecipePublishRequest(String coverImageUrl) { public RecipePublishRequest { coverImageUrl=coverImageUrl==null?"":coverImageUrl; } }
    public record RecipeRequest(String description, String tips, List<IngredientRequest> ingredients, List<RecipeStepRequest> steps) { public RecipeRequest { description=description==null?"":description; tips=tips==null?"":tips; ingredients=ingredients==null?List.of():ingredients; steps=steps==null?List.of():steps; } }
    public record SaleRequest(UUID storeId, String saleStatus, String inventoryStatus) {}
    public record WorkflowRequest(UUID storeId, String name, int priority, UUID categoryId, boolean isDefault, List<String> orderTypes, int minAmount, int maxAmount, UUID groupId, List<UUID> candidateUserIds) { public WorkflowRequest { orderTypes=orderTypes==null?List.of("DINE_IN","PICKUP"):orderTypes; candidateUserIds=candidateUserIds==null?List.of():candidateUserIds; maxAmount=maxAmount==0?Integer.MAX_VALUE:maxAmount; } }
}
