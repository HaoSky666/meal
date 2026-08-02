package com.haosky.meal.bootstrap;

import java.util.List;
import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class DemoDataInitializer implements ApplicationRunner {
    public static final UUID TENANT = UUID.fromString("10000000-0000-0000-0000-000000000001");
    public static final UUID STORE = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    public DemoDataInitializer(JdbcTemplate jdbc, PasswordEncoder passwords) { this.jdbc = jdbc; this.passwords = passwords; }

    @Override @Transactional
    public void run(ApplicationArguments args) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM tenant", Integer.class);
        if (count != null && count > 0) return;
        jdbc.update("INSERT INTO tenant(id,name,status) VALUES (?,?,?)", TENANT, "昊食餐饮", "ACTIVE");
        jdbc.update("INSERT INTO store(id,tenant_id,name,status,business_hours,contact,pickup_note) VALUES (?,?,?,?,CAST(? AS jsonb),?,?)", STORE, TENANT, "昊食中心店", "OPEN", "{\"start\":\"06:00\",\"end\":\"23:00\"}", "021-88886666", "下单后请留意叫号");
        UUID adminRole = role("TENANT_ADMIN", "租户管理员", List.of("STORE_MANAGE","USER_MANAGE","ROLE_MANAGE","DISH_MANAGE","WORKFLOW_MANAGE","ORDER_MANAGE","WORK_ORDER_HANDLE","AUDIT_VIEW","MONITOR_VIEW"), "TENANT");
        UUID storeRole = role("STORE_ADMIN", "店铺管理员", List.of("DISH_MANAGE","WORKFLOW_MANAGE","ORDER_MANAGE","WORK_ORDER_HANDLE","AUDIT_VIEW"), "STORE");
        UUID handlerRole = role("HANDLER", "处理员", List.of("WORK_ORDER_HANDLE"), "GROUP");
        UUID customerRole = role("CUSTOMER", "顾客", List.of("ORDER_CREATE","ORDER_VIEW_SELF"), "SELF");
        UUID admin = user("30000000-0000-0000-0000-000000000001", "admin", "系统管理员", "admin123", "ADMIN", adminRole);
        UUID xiaolin = user("30000000-0000-0000-0000-000000000002", "xiaolin", "小林", "demo123", "MERCHANT", storeRole);
        UUID ajie = user("30000000-0000-0000-0000-000000000003", "ajie", "阿杰", "demo123", "MERCHANT", handlerRole);
        UUID drink = user("30000000-0000-0000-0000-000000000004", "zhoushifu", "周师傅", "demo123", "MERCHANT", storeRole);
        user("30000000-0000-0000-0000-000000000005", "customer", "演示顾客", "demo123", "CUSTOMER", customerRole);
        for (UUID user : List.of(admin, xiaolin, ajie, drink)) jdbc.update("INSERT INTO user_store(user_id,store_id) VALUES (?,?)", user, STORE);
        UUID kitchen = group("40000000-0000-0000-0000-000000000001", "后厨");
        UUID drinkGroup = group("40000000-0000-0000-0000-000000000002", "饮品台");
        for (UUID user : List.of(xiaolin, ajie)) jdbc.update("INSERT INTO group_member(group_id,user_id) VALUES (?,?)", kitchen, user);
        jdbc.update("INSERT INTO group_member(group_id,user_id) VALUES (?,?)", drinkGroup, drink);
        category("50000000-0000-0000-0000-000000000001", "热菜", 10);
        category("50000000-0000-0000-0000-000000000002", "炖菜", 20);
        category("50000000-0000-0000-0000-000000000003", "主食", 30);
        category("50000000-0000-0000-0000-000000000004", "饮品", 40);
        dish("60000000-0000-0000-0000-000000000001", "50000000-0000-0000-0000-000000000001", "宫保鸡丁", "鸡腿肉、花生与干辣椒，咸鲜微辣。", 3200,
                List.of(new String[]{"准备食材", "鸡腿肉切丁并抓匀。", "300"}, new String[]{"滑炒鸡丁", "热锅下油快速滑炒。", "240"}, new String[]{"合炒收汁", "加入花生和调味汁收汁。", "180"}));
        dish("60000000-0000-0000-0000-000000000002", "50000000-0000-0000-0000-000000000002", "番茄牛腩", "慢炖牛腩配酸甜番茄汤汁。", 4600,
                List.of(new String[]{"牛腩预处理", "牛腩焯水洗净。", "480"}, new String[]{"炖煮装盘", "加入番茄和高汤炖至软烂。", "2400"}));
        dish("60000000-0000-0000-0000-000000000003", "50000000-0000-0000-0000-000000000003", "葱油拌面", "现熬葱油与细面。", 1800,
                List.of(new String[]{"煮面", "面条煮至无硬芯。", "240"}, new String[]{"拌面", "加入葱油拌匀。", "120"}));
        dish("60000000-0000-0000-0000-000000000004", "50000000-0000-0000-0000-000000000004", "鲜柠气泡水", "鲜柠檬与冰爽气泡水。", 1200,
                List.of(new String[]{"切配柠檬", "柠檬洗净切片。", "120"}, new String[]{"调制饮品", "加入冰块与气泡水。", "60"}));
        workflow("70000000-0000-0000-0000-000000000001", "后厨默认路由", 10, null, kitchen, List.of(xiaolin, ajie));
        workflow("70000000-0000-0000-0000-000000000002", "饮品专用路由", 100, "50000000-0000-0000-0000-000000000004", drinkGroup, List.of(drink));
    }

    private UUID role(String code, String name, List<String> permissions, String scope) {
        UUID id = UUID.randomUUID();
        String json = "[\"" + String.join("\",\"", permissions) + "\"]";
        jdbc.update("INSERT INTO role(id,tenant_id,code,name,permissions,data_scope) VALUES (?,?,?,?,CAST(? AS jsonb),?)", id, TENANT, code, name, json, scope);
        return id;
    }
    private UUID user(String idValue, String account, String name, String password, String type, UUID role) {
        UUID id = UUID.fromString(idValue);
        jdbc.update("INSERT INTO app_user(id,tenant_id,account,name,password_hash,user_type,role_id,status) VALUES (?,?,?,?,?,?,?,?)", id, TENANT, account, name, passwords.encode(password), type, role, "ACTIVE");
        return id;
    }
    private UUID group(String idValue, String name) {
        UUID id = UUID.fromString(idValue);
        jdbc.update("INSERT INTO handling_group(id,tenant_id,store_id,name,terminal_types) VALUES (?,?,?,?,CAST(? AS jsonb))", id, TENANT, STORE, name, "[\"ANDROID_B\",\"PC\"]");
        return id;
    }
    private void category(String idValue, String name, int sort) {
        jdbc.update("INSERT INTO dish_category(id,tenant_id,name,sort_no,status) VALUES (?,?,?,?,?)", UUID.fromString(idValue), TENANT, name, sort, "ACTIVE");
    }

    private void dish(String idValue, String categoryValue, String name, String description, int price, List<String[]> steps) {
        UUID dishId = UUID.fromString(idValue);
        UUID categoryId = UUID.fromString(categoryValue);
        UUID skuId = UUID.nameUUIDFromBytes((idValue + "-default").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        UUID versionId = UUID.randomUUID();
        jdbc.update("INSERT INTO dish(id,tenant_id,category_id,name,description,status) VALUES (?,?,?,?,?,?)", dishId, TENANT, categoryId, name, description, "ON_SALE");
        jdbc.update("INSERT INTO dish_sku(id,tenant_id,dish_id,name,spec,price,status) VALUES (?,?,?,?,CAST(? AS jsonb),?,?)", skuId, TENANT, dishId, "标准份", "{}", price, "ACTIVE");
        jdbc.update("INSERT INTO store_dish(store_id,dish_id,sale_status,inventory_status) VALUES (?,?,?,?)", STORE, dishId, "ON_SALE", "AVAILABLE");
        jdbc.update("INSERT INTO recipe_version(id,tenant_id,dish_id,version_no,status,published_at) VALUES (?,?,?,?,?,now())", versionId, TENANT, dishId, 1, "PUBLISHED");
        for (int index = 0; index < steps.size(); index++) {
            String[] step = steps.get(index);
            jdbc.update("INSERT INTO recipe_step(tenant_id,recipe_version_id,step_no,title,instruction,duration_seconds) VALUES (?,?,?,?,?,?)", TENANT, versionId, index + 1, step[0], step[1], Integer.parseInt(step[2]));
        }
    }

    private void workflow(String idValue, String name, int priority, String categoryValue, UUID groupId, List<UUID> candidates) {
        UUID workflowId = UUID.fromString(idValue);
        UUID versionId = UUID.randomUUID();
        String category = categoryValue == null ? "null" : "\"" + categoryValue + "\"";
        String candidateJson = candidates.stream().map(id -> "\"" + id + "\"").collect(java.util.stream.Collectors.joining(","));
        String rules = "{\"categoryId\":" + category + ",\"default\":" + (categoryValue == null) + ",\"groupId\":\"" + groupId + "\",\"candidateUserIds\":[" + candidateJson + "]}";
        jdbc.update("INSERT INTO workflow(id,tenant_id,store_id,name,status,current_version) VALUES (?,?,?,?,?,?)", workflowId, TENANT, STORE, name, "PUBLISHED", 1);
        jdbc.update("INSERT INTO workflow_version(id,tenant_id,workflow_id,version_no,priority,rules,status,effective_at,published_at) VALUES (?,?,?,?,?,CAST(? AS jsonb),?,?,now())", versionId, TENANT, workflowId, 1, priority, rules, "PUBLISHED", java.sql.Timestamp.from(java.time.Instant.now()));
    }
}
