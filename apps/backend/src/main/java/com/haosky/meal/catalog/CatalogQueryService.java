package com.haosky.meal.catalog;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class CatalogQueryService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public CatalogQueryService(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc = jdbc; this.json = json; }

    public List<Map<String, Object>> stores(UUID tenantId) {
        return jdbc.query("SELECT id,name,status,business_hours::text,contact,pickup_note,timezone FROM store WHERE tenant_id=? AND status<>'DELETED' ORDER BY name", (rs, row) -> Map.of(
                "id", rs.getObject("id"), "name", rs.getString("name"), "status", rs.getString("status"),
                "businessHours", parse(rs.getString("business_hours")), "contact", nullable(rs.getString("contact")),
                "pickupNote", nullable(rs.getString("pickup_note")), "timezone", rs.getString("timezone")), tenantId);
    }

    public List<Map<String, Object>> menu(UUID tenantId, UUID storeId, boolean includeUnavailable) {
        String availability = includeUnavailable ? "" : " AND d.status='ON_SALE' AND sd.sale_status='ON_SALE' AND sd.inventory_status='AVAILABLE'";
        return jdbc.query("""
                SELECT d.id,d.category_id,c.name category_name,d.name,d.description,d.image_url,d.status,
                       sd.sale_status,sd.inventory_status,ds.id sku_id,ds.name sku_name,ds.spec::text,
                       COALESCE(sd.price_override,ds.price) price
                FROM dish d JOIN dish_category c ON c.id=d.category_id
                JOIN dish_sku ds ON ds.dish_id=d.id AND ds.status='ACTIVE'
                JOIN store_dish sd ON sd.dish_id=d.id AND sd.store_id=?
                WHERE d.tenant_id=? AND d.status<>'DELETED' AND c.status<>'DELETED'
                """ + availability + " ORDER BY c.sort_no,d.name,ds.price", (rs, row) -> dishRow(rs), storeId, tenantId);
    }

    public List<Map<String, Object>> categories(UUID tenantId) {
        return jdbc.query("SELECT id,name,sort_no,display_periods::text,status FROM dish_category WHERE tenant_id=? AND status<>'DELETED' ORDER BY sort_no,name", (rs, row) -> Map.of(
                "id", rs.getObject("id"), "name", rs.getString("name"), "sortNo", rs.getInt("sort_no"),
                "displayPeriods", parse(rs.getString("display_periods")), "status", rs.getString("status")), tenantId);
    }

    public List<Map<String, Object>> recipe(UUID tenantId, UUID dishId) {
        return jdbc.query("""
                SELECT rs.step_no,rs.title,rs.instruction,rs.duration_seconds,rs.media_url,rv.version_no
                FROM recipe_version rv JOIN recipe_step rs ON rs.recipe_version_id=rv.id
                WHERE rv.tenant_id=? AND rv.dish_id=? AND rv.status='PUBLISHED'
                  AND rv.version_no=(SELECT max(version_no) FROM recipe_version WHERE dish_id=? AND status='PUBLISHED')
                ORDER BY rs.step_no
                """, (rs, row) -> Map.of("stepNo", rs.getInt("step_no"), "title", rs.getString("title"),
                "instruction", rs.getString("instruction"), "durationSeconds", rs.getInt("duration_seconds"),
                "mediaUrl", nullable(rs.getString("media_url")), "versionNo", rs.getInt("version_no")), tenantId, dishId, dishId);
    }

    public Map<String, Object> recipeContent(UUID tenantId, UUID dishId) {
        List<Map<String, Object>> versions = jdbc.queryForList("""
                SELECT id,version_no,description,tips,ingredients::text FROM recipe_version
                WHERE tenant_id=? AND dish_id=? AND status='PUBLISHED' ORDER BY version_no DESC LIMIT 1
                """, tenantId, dishId);
        if (versions.isEmpty()) return Map.of("description", "", "tips", "", "ingredients", List.of(), "steps", List.of(), "versionNo", 0);
        Map<String, Object> version = versions.getFirst();
        return Map.of("description", nullable((String) version.get("description")), "tips", nullable((String) version.get("tips")), "ingredients", parse((String) version.get("ingredients")),
                "steps", recipe(tenantId, dishId), "versionNo", ((Number) version.get("version_no")).intValue());
    }

    private Map<String, Object> dishRow(ResultSet rs) throws java.sql.SQLException {
        return Map.ofEntries(Map.entry("id", rs.getObject("id")), Map.entry("categoryId", rs.getObject("category_id")),
                Map.entry("categoryName", rs.getString("category_name")), Map.entry("name", rs.getString("name")),
                Map.entry("description", nullable(rs.getString("description"))), Map.entry("imageUrl", nullable(rs.getString("image_url"))),
                Map.entry("status", rs.getString("status")), Map.entry("saleStatus", rs.getString("sale_status")),
                Map.entry("inventoryStatus", rs.getString("inventory_status")), Map.entry("skuId", rs.getObject("sku_id")),
                Map.entry("skuName", rs.getString("sku_name")), Map.entry("spec", parse(rs.getString("spec"))), Map.entry("price", rs.getInt("price")));
    }

    private Object parse(String value) {
        try { return json.readValue(value, new TypeReference<>() {}); }
        catch (Exception exception) { throw new IllegalStateException("JSON 数据损坏", exception); }
    }
    private String nullable(String value) { return value == null ? "" : value; }
}
