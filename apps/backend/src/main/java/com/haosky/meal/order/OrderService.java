package com.haosky.meal.order;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haosky.meal.catalog.CatalogQueryService;
import com.haosky.meal.common.ApiException;
import com.haosky.meal.security.MealPrincipal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final CatalogQueryService catalog;
    public OrderService(JdbcTemplate jdbc, ObjectMapper json, CatalogQueryService catalog) { this.jdbc = jdbc; this.json = json; this.catalog = catalog; }

    @Transactional
    public Map<String, Object> create(MealPrincipal principal, CreateOrder request, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED", "必须提供幂等键");
        List<Map<String, Object>> existing = jdbc.queryForList("SELECT id FROM customer_order WHERE tenant_id=? AND customer_id=? AND idempotency_key=?", principal.tenantId(), principal.userId(), idempotencyKey);
        if (!existing.isEmpty()) return detail(principal, (UUID) existing.getFirst().get("id"));
        Integer open = jdbc.queryForObject("SELECT count(*) FROM store WHERE id=? AND tenant_id=? AND status='OPEN'", Integer.class, request.storeId(), principal.tenantId());
        if (open == null || open == 0) throw new ApiException(HttpStatus.CONFLICT, "STORE_CLOSED", "门店当前未营业");
        if (request.items() == null || request.items().isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_CART", "购物车不能为空");

        List<PricedItem> items = request.items().stream().map(item -> price(principal, request.storeId(), item)).toList();
        int total = items.stream().mapToInt(item -> item.price() * item.quantity()).sum();
        UUID orderId = UUID.randomUUID();
        String orderNo = "HS" + DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC).format(Instant.now()) + String.format("%04d", Math.abs(orderId.hashCode()) % 10000);
        jdbc.update("""
                INSERT INTO customer_order(id,order_no,tenant_id,store_id,customer_id,order_type,source,note,status,total_amount,idempotency_key)
                VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """, orderId, orderNo, principal.tenantId(), request.storeId(), principal.userId(), request.orderType(), "ANDROID_C", request.note(), "PENDING_ACCEPTANCE", total, idempotencyKey);
        jdbc.update("INSERT INTO order_status_history(tenant_id,order_id,to_status,operator_id,reason) VALUES (?,?,?,?,?)", principal.tenantId(), orderId, "PENDING_ACCEPTANCE", principal.userId(), "下单成功");

        Map<UUID, RoutedGroup> groups = new LinkedHashMap<>();
        for (PricedItem item : items) {
            UUID orderItemId = UUID.randomUUID();
            String snapshot = toJson(Map.of("dishId", item.dishId(), "skuId", item.skuId(), "dishName", item.dishName(), "skuName", item.skuName(), "categoryId", item.categoryId(), "unitPrice", item.price()));
            String recipe = toJson(catalog.recipeContent(principal.tenantId(), item.dishId()));
            jdbc.update("INSERT INTO order_item(id,tenant_id,order_id,dish_id,sku_id,quantity,unit_price,snapshot,recipe_snapshot) VALUES (?,?,?,?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb))",
                    orderItemId, principal.tenantId(), orderId, item.dishId(), item.skuId(), item.quantity(), item.price(), snapshot, recipe);
            Route route = route(principal.tenantId(), request.storeId(), item.categoryId());
            groups.computeIfAbsent(route.versionId(), ignored -> new RoutedGroup(route, new ArrayList<>())).itemIds().add(new WorkItem(orderItemId, item.quantity()));
        }
        for (RoutedGroup group : groups.values()) createWorkOrder(principal, request.storeId(), orderId, group);
        audit(principal, "ORDER_CREATE", "ORDER", orderId, null, Map.of("totalAmount", total, "workOrderCount", groups.size()));
        return detail(principal, orderId);
    }

    public List<Map<String, Object>> mine(MealPrincipal principal) {
        return jdbc.query("SELECT id FROM customer_order WHERE tenant_id=? AND customer_id=? ORDER BY created_at DESC", (rs, row) -> detail(principal, rs.getObject(1, UUID.class)), principal.tenantId(), principal.userId());
    }

    public Map<String, Object> detail(MealPrincipal principal, UUID orderId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM customer_order WHERE id=? AND tenant_id=? AND customer_id=?", orderId, principal.tenantId(), principal.userId());
        if (rows.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "订单不存在");
        Map<String, Object> result = new LinkedHashMap<>(rows.getFirst());
        result.put("items", jdbc.query("SELECT quantity,unit_price,snapshot::text,recipe_snapshot::text FROM order_item WHERE order_id=? ORDER BY id", (rs, row) -> Map.of("quantity", rs.getInt("quantity"), "unitPrice", rs.getInt("unit_price"), "snapshot", parse(rs.getString("snapshot")), "recipeSnapshot", customerRecipeSnapshot(parse(rs.getString("recipe_snapshot")))), orderId));
        result.put("timeline", jdbc.queryForList("SELECT from_status,to_status,reason,created_at FROM order_status_history WHERE order_id=? ORDER BY id", orderId));
        return result;
    }

    @Transactional
    public Map<String, Object> cancel(MealPrincipal principal, UUID orderId, String reason) {
        int changed = jdbc.update("UPDATE customer_order SET status='CANCELED',version=version+1,updated_at=now() WHERE id=? AND tenant_id=? AND customer_id=? AND status='PENDING_ACCEPTANCE'", orderId, principal.tenantId(), principal.userId());
        if (changed == 0) throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATUS", "订单不存在或当前状态不能取消");
        jdbc.update("UPDATE work_order SET status='CANCELED',version=version+1 WHERE order_id=? AND status='PENDING'", orderId);
        jdbc.update("INSERT INTO order_status_history(tenant_id,order_id,from_status,to_status,operator_id,reason) VALUES (?,?,?,?,?,?)", principal.tenantId(), orderId, "PENDING_ACCEPTANCE", "CANCELED", principal.userId(), reason);
        outbox(principal.tenantId(), orderId, "ORDER_CANCELED", Map.of("orderId", orderId, "customerId", principal.userId()));
        audit(principal, "ORDER_CANCEL", "ORDER", orderId, null, Map.of("reason", reason));
        return detail(principal, orderId);
    }

    private PricedItem price(MealPrincipal principal, UUID storeId, ItemRequest request) {
        List<PricedItem> rows = jdbc.query("""
                SELECT d.id dish_id,d.category_id,d.name dish_name,ds.id sku_id,ds.name sku_name,COALESCE(sd.price_override,ds.price) price
                FROM dish_sku ds JOIN dish d ON d.id=ds.dish_id JOIN store_dish sd ON sd.dish_id=d.id
                WHERE ds.id=? AND sd.store_id=? AND d.tenant_id=? AND d.status='ON_SALE' AND ds.status='ACTIVE' AND sd.sale_status='ON_SALE' AND sd.inventory_status='AVAILABLE'
                """, (rs, row) -> new PricedItem(rs.getObject("dish_id", UUID.class), rs.getObject("category_id", UUID.class), rs.getString("dish_name"), rs.getObject("sku_id", UUID.class), rs.getString("sku_name"), rs.getInt("price"), Math.max(1, Math.min(99, request.quantity()))), request.skuId(), storeId, principal.tenantId());
        if (rows.size() != 1) throw new ApiException(HttpStatus.CONFLICT, "DISH_UNAVAILABLE", "部分菜品不可售，请刷新菜单");
        return rows.getFirst();
    }

    private Route route(UUID tenantId, UUID storeId, UUID categoryId) {
        List<Route> routes = jdbc.query("""
                SELECT wv.id,wv.version_no,wv.rules::text FROM workflow w JOIN workflow_version wv ON wv.workflow_id=w.id
                WHERE w.tenant_id=? AND w.store_id=? AND w.status='PUBLISHED' AND wv.status='PUBLISHED'
                  AND wv.version_no=w.current_version AND wv.effective_at<=now()
                ORDER BY wv.priority DESC
                """, (rs, row) -> {
            Map<String, Object> rules = parseMap(rs.getString("rules"));
            Object category = rules.get("categoryId");
            boolean matches = category != null && categoryId.toString().equals(category.toString()) || Boolean.TRUE.equals(rules.get("default"));
            if (!matches) return null;
            List<UUID> candidates = ((List<?>) rules.get("candidateUserIds")).stream().map(Object::toString).map(UUID::fromString).toList();
            return new Route(rs.getObject("id", UUID.class), rs.getInt("version_no"), UUID.fromString(rules.get("groupId").toString()), candidates, rules);
        }, tenantId, storeId).stream().filter(java.util.Objects::nonNull)
                .map(route -> activeRoute(tenantId, storeId, route))
                .filter(java.util.Objects::nonNull).toList();
        if (routes.isEmpty()) throw new ApiException(HttpStatus.CONFLICT, "ROUTING_FAILED", "菜品没有可用的已发布路由规则");
        Route exact = routes.stream().filter(item -> item.rules().get("categoryId") != null && !item.rules().get("categoryId").toString().isBlank()).findFirst().orElse(null);
        return exact == null ? routes.getFirst() : exact;
    }

    private Route activeRoute(UUID tenantId, UUID storeId, Route route) {
        Integer groupCount = jdbc.queryForObject("SELECT count(*) FROM handling_group WHERE id=? AND tenant_id=? AND store_id=? AND status='ACTIVE'", Integer.class, route.groupId(), tenantId, storeId);
        if (groupCount == null || groupCount == 0) return null;
        List<UUID> candidates = route.candidates().stream().filter(candidate -> {
            Integer count = jdbc.queryForObject("""
                    SELECT count(*) FROM app_user u
                    JOIN group_member gm ON gm.user_id=u.id AND gm.group_id=?
                    JOIN user_store us ON us.user_id=u.id AND us.store_id=?
                    WHERE u.id=? AND u.tenant_id=? AND u.status='ACTIVE'
                    """, Integer.class, route.groupId(), storeId, candidate, tenantId);
            return count != null && count > 0;
        }).toList();
        return candidates.isEmpty() ? null : new Route(route.versionId(), route.versionNo(), route.groupId(), candidates, route.rules());
    }

    private void createWorkOrder(MealPrincipal principal, UUID storeId, UUID orderId, RoutedGroup group) {
        UUID workId = UUID.randomUUID();
        jdbc.update("INSERT INTO work_order(id,tenant_id,store_id,order_id,workflow_version_id,group_id,status) VALUES (?,?,?,?,?,?,?)", workId, principal.tenantId(), storeId, orderId, group.route().versionId(), group.route().groupId(), "PENDING");
        group.route().candidates().forEach(candidate -> jdbc.update("INSERT INTO work_order_candidate(work_order_id,target_type,target_id) VALUES (?,?,?)", workId, "USER", candidate));
        group.itemIds().forEach(item -> jdbc.update("INSERT INTO work_order_item(work_order_id,order_item_id,quantity) VALUES (?,?,?)", workId, item.id(), item.quantity()));
        jdbc.update("INSERT INTO route_record(tenant_id,order_id,work_order_id,workflow_version_id,rule_id,targets,reason) VALUES (?,?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb))", principal.tenantId(), orderId, workId, group.route().versionId(), "CATEGORY_OR_DEFAULT", toJson(group.route().candidates()), toJson(group.route().rules()));
        outbox(principal.tenantId(), workId, "WORK_ORDER_CREATED", Map.of("workOrderId", workId, "orderId", orderId, "candidateIds", group.route().candidates()));
    }

    void outbox(UUID tenantId, UUID aggregateId, String type, Object payload) { jdbc.update("INSERT INTO outbox_event(tenant_id,aggregate_id,event_type,payload,status) VALUES (?,?,?,CAST(? AS jsonb),?)", tenantId, aggregateId, type, toJson(payload), "PENDING"); }
    void audit(MealPrincipal principal, String action, String type, UUID target, Object before, Object after) { jdbc.update("INSERT INTO audit_log(tenant_id,operator_id,action,target_type,target_id,before_data,after_data) VALUES (?,?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb))", principal.tenantId(), principal.userId(), action, type, target.toString(), before == null ? null : toJson(before), after == null ? null : toJson(after)); }
    private Object parse(String value) { try { return json.readValue(value, Object.class); } catch (Exception exception) { throw new IllegalStateException(exception); } }
    private Object customerRecipeSnapshot(Object value) { return value instanceof Map<?, ?> map && map.get("steps") instanceof List<?> steps ? steps : value; }
    private Map<String, Object> parseMap(String value) { try { return json.readValue(value, new TypeReference<>() {}); } catch (Exception exception) { throw new IllegalStateException(exception); } }
    private String toJson(Object value) { try { return json.writeValueAsString(value); } catch (Exception exception) { throw new IllegalStateException(exception); } }

    public record CreateOrder(UUID storeId, String orderType, String note, List<ItemRequest> items) {}
    public record ItemRequest(UUID skuId, int quantity) {}
    private record PricedItem(UUID dishId, UUID categoryId, String dishName, UUID skuId, String skuName, int price, int quantity) {}
    private record Route(UUID versionId, int versionNo, UUID groupId, List<UUID> candidates, Map<String, Object> rules) {}
    private record WorkItem(UUID id, int quantity) {}
    private record RoutedGroup(Route route, List<WorkItem> itemIds) {}
}
