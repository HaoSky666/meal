package com.haosky.meal;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FullSystemIntegrationTests {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine").withDatabaseName("meal_test").withUsername("meal").withPassword("meal_test_password");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.rabbitmq.listener.simple.auto-startup", () -> false);
        registry.add("meal.outbox.enabled", () -> false);
        registry.add("meal.jwt-secret", () -> "integration-test-secret-at-least-thirty-two-bytes");
    }

    @LocalServerPort int port;
    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    static String customerToken;
    static String adminToken;
    static UUID storeId;
    static UUID skuId;
    static UUID dishId;
    static UUID orderId;

    @Test @Order(1)
    void authenticationAndDataScope() {
        ResponseEntity<Map> invalid = http.postForEntity(url("/api/auth/login"), Map.of("account", "admin", "password", "wrong"), Map.class);
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        Map<String, Object> customer = login("customer", "demo123");
        Map<String, Object> admin = login("admin", "admin123");
        customerToken = customer.get("accessToken").toString(); adminToken = admin.get("accessToken").toString();
        assertThat(get("/api/admin/dashboard", customerToken).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get("/api/auth/me", customerToken).getStatusCode()).isEqualTo(HttpStatus.OK);

        Map<String, Object> registration = Map.of("account", "new_customer", "name", "新顾客", "password", "meal2026", "deviceId", "integration-register");
        ResponseEntity<Map> registered = http.postForEntity(url("/api/auth/register"), registration, Map.class);
        assertThat(registered.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> registeredUser = json.convertValue(registered.getBody().get("user"), Map.class);
        assertThat(registeredUser.get("userType")).isEqualTo("CUSTOMER");
        assertThat(bodyList(get("/api/c/stores", registered.getBody().get("accessToken").toString()))).isNotEmpty();
        assertThat(jdbc.queryForObject("SELECT password_hash FROM app_user WHERE account='new_customer'", String.class)).startsWith("$2");
        assertThat(http.postForEntity(url("/api/auth/register"), registration, Map.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(http.postForEntity(url("/api/auth/register"), Map.of("account", "weak_user", "name", "弱密码", "password", "12345678"), Map.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test @Order(2)
    void menuOrderAndAtomicWorkFlow() {
        List<Map<String, Object>> stores = bodyList(get("/api/c/stores", customerToken)); storeId = UUID.fromString(stores.getFirst().get("id").toString());
        List<Map<String, Object>> menu = bodyList(get("/api/c/stores/" + storeId + "/menu", customerToken));
        dishId = UUID.fromString(menu.getFirst().get("id").toString()); skuId = UUID.fromString(menu.getFirst().get("skuId").toString());
        Map<String, Object> payload = Map.of("storeId", storeId, "orderType", "PICKUP", "note", "集成测试", "items", List.of(Map.of("skuId", skuId, "quantity", 2)));
        HttpHeaders headers = bearer(customerToken); headers.set("Idempotency-Key", "integration-order");
        ResponseEntity<Map> created = http.exchange(url("/api/c/orders"), HttpMethod.POST, new HttpEntity<>(payload, headers), Map.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK); orderId = UUID.fromString(created.getBody().get("id").toString());
        ResponseEntity<Map> repeated = http.exchange(url("/api/c/orders"), HttpMethod.POST, new HttpEntity<>(payload, headers), Map.class);
        assertThat(repeated.getBody().get("id").toString()).isEqualTo(orderId.toString());

        String workerToken = login("xiaolin", "demo123").get("accessToken").toString();
        List<Map<String, Object>> works = bodyList(get("/api/b/work-orders", workerToken)); Map<String, Object> work = works.stream().filter(item -> orderId.toString().equals(item.get("order_id").toString())).findFirst().orElseThrow();
        UUID workId = UUID.fromString(work.get("id").toString()); int version = ((Number) work.get("version")).intValue();
        Map<String, Object> accepted = post("/api/b/work-orders/" + workId + "/accept", workerToken, Map.of("version", version));
        ResponseEntity<Map> conflict = exchangePost("/api/b/work-orders/" + workId + "/accept", workerToken, Map.of("version", version));
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        post("/api/b/work-orders/" + workId + "/complete", workerToken, Map.of("version", accepted.get("version")));
        Map<String, Object> completed = json.convertValue(get("/api/c/orders/" + orderId, customerToken).getBody(), Map.class);
        assertThat(completed.get("status")).isEqualTo("COMPLETED");
    }

    @Test @Order(3)
    void adminCrudAndAudit() {
        ResponseEntity<Map> category = exchangePost("/api/admin/categories", adminToken, Map.of("name", "测试分类", "sortNo", 99, "status", "ACTIVE"));
        assertThat(category.getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<Map> store = exchangePost("/api/admin/stores", adminToken, Map.of("name", "测试分店", "status", "OPEN", "contact", "021-10000000"));
        assertThat(store.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> audits = bodyList(get("/api/admin/audit-logs", adminToken));
        assertThat(audits).anyMatch(item -> "STORE_CREATE".equals(item.get("action"))).anyMatch(item -> "CATEGORY_CREATE".equals(item.get("action")));
    }

    @Test @Order(4)
    void refreshRotationAndLogout() {
        Map<String, Object> login = login("customer", "demo123");
        String original = login.get("refreshToken").toString();
        ResponseEntity<Map> refreshed = http.postForEntity(url("/api/auth/refresh"), Map.of("refreshToken", original, "deviceId", "rotated"), Map.class);
        assertThat(refreshed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(http.postForEntity(url("/api/auth/refresh"), Map.of("refreshToken", original), Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        String replacement = refreshed.getBody().get("refreshToken").toString();
        assertThat(http.postForEntity(url("/api/auth/logout"), Map.of("refreshToken", replacement), Void.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(http.postForEntity(url("/api/auth/refresh"), Map.of("refreshToken", replacement), Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test @Order(5)
    void recipeDraftPublishAndGovernance() {
        List<Map<String, Object>> before = bodyList(get("/api/admin/dishes/" + dishId + "/recipe", adminToken));
        Map<String, Object> draft = Map.of("description", "酱香浓郁，适合配米饭。", "tips", "小火慢炖更入味。", "ingredients", List.of(Map.of("name", "仔排", "amount", "500g")), "steps", List.of(
                Map.of("title", "备料复核", "instruction", "核对当日食材批次", "durationSeconds", 30),
                Map.of("title", "标准出餐", "instruction", "按标准份量装盘", "durationSeconds", 45)));
        assertThat(exchangePut("/api/admin/dishes/" + dishId + "/recipe-draft", adminToken, draft).getStatusCode()).isEqualTo(HttpStatus.OK);
        String importedCover = "/api/assets/catalog/imported-cover.jpg";
        Map<String, Object> published = post("/api/admin/dishes/" + dishId + "/recipe-publish", adminToken, Map.of("coverImageUrl", importedCover));
        assertThat(((Number) published.get("version")).intValue()).isGreaterThan(1);
        assertThat(published.get("coverImageUrl")).isEqualTo(importedCover);
        List<Map<String, Object>> after = bodyList(get("/api/admin/dishes/" + dishId + "/recipe", adminToken));
        assertThat(after).hasSize(2);
        assertThat(before).isNotEmpty();
        Map<String, Object> content = json.convertValue(get("/api/admin/dishes/" + dishId + "/recipe-content", adminToken).getBody(), Map.class);
        assertThat(content.get("description")).isEqualTo("酱香浓郁，适合配米饭。");
        assertThat(content.get("tips")).isEqualTo("小火慢炖更入味。");
        assertThat((List<?>) content.get("ingredients")).hasSize(1);
        assertThat(bodyList(get("/api/admin/stores/" + storeId + "/menu", adminToken))).anyMatch(item -> dishId.toString().equals(item.get("id").toString()) && importedCover.equals(item.get("imageUrl")));

        Map<String, Object> exceptionOrder = createOrder("governance-exception");
        String workerToken = login("xiaolin", "demo123").get("accessToken").toString();
        Map<String, Object> exceptionWork = workForOrder(workerToken, exceptionOrder.get("id").toString());
        Map<String, Object> accepted = post("/api/b/work-orders/" + exceptionWork.get("id") + "/accept", workerToken, Map.of("version", exceptionWork.get("version")));
        Map<String, Object> exceptional = post("/api/b/work-orders/" + exceptionWork.get("id") + "/report-exception", workerToken, Map.of("version", accepted.get("version"), "reason", "设备临时故障"));
        assertThat(exceptional.get("status")).isEqualTo("EXCEPTION");
        Map<String, Object> restored = post("/api/admin/work-orders/" + exceptionWork.get("id") + "/restore", adminToken, Map.of());
        assertThat(restored.get("status")).isEqualTo("PROCESSING");

        Map<String, Object> rerouteOrder = createOrder("governance-reroute");
        UUID candidateId = jdbc.queryForObject("SELECT id FROM app_user WHERE account='xiaolin'", UUID.class);
        UUID groupId = jdbc.queryForObject("SELECT group_id FROM group_member WHERE user_id=? ORDER BY group_id LIMIT 1", UUID.class, candidateId);
        Map<String, Object> rerouted = post("/api/admin/orders/" + rerouteOrder.get("id") + "/reroute", adminToken,
                Map.of("groupId", groupId, "candidateUserIds", List.of(candidateId), "reason", "集成测试人工重路由"));
        assertThat(rerouted.get("status")).isEqualTo("PENDING_ACCEPTANCE");
        assertThat(bodyList(get("/api/b/work-orders", workerToken))).anyMatch(item -> rerouted.get("workOrderId").toString().equals(item.get("id").toString()));
    }

    @Test @Order(6)
    void pcWorkbenchAndDishEditing() {
        UUID categoryId = jdbc.queryForObject("SELECT category_id FROM dish WHERE id=?", UUID.class, dishId);
        Map<String, Object> dish = Map.of(
                "storeId", storeId, "categoryId", categoryId, "name", "后台编辑菜品", "description", "价格已更新",
                "status", "ON_SALE", "skuName", "标准份", "price", 1888, "spec", Map.of());
        assertThat(exchangePut("/api/admin/dishes/" + dishId, adminToken, dish).getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> menu = bodyList(get("/api/c/stores/" + storeId + "/menu", customerToken));
        assertThat(menu).anyMatch(item -> dishId.toString().equals(item.get("id").toString()) && ((Number) item.get("price")).intValue() == 1888);

        assertThat(exchangePost("/api/admin/dishes/" + dishId + "/sale-status", adminToken,
                Map.of("storeId", storeId, "saleStatus", "ON_SALE", "inventoryStatus", "SOLD_OUT")).getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> soldOutMenu = bodyList(get("/api/c/stores/" + storeId + "/menu", customerToken));
        assertThat(soldOutMenu).anyMatch(item -> dishId.toString().equals(item.get("id").toString()) && "SOLD_OUT".equals(item.get("inventoryStatus")));
        Map<String, Object> soldOutOrder = Map.of("storeId", storeId, "orderType", "PICKUP", "note", "售罄校验", "items", List.of(Map.of("skuId", skuId, "quantity", 1)));
        HttpHeaders soldOutHeaders = bearer(customerToken); soldOutHeaders.set("Idempotency-Key", "sold-out-order");
        assertThat(http.exchange(url("/api/c/orders"), HttpMethod.POST, new HttpEntity<>(soldOutOrder, soldOutHeaders), Map.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(exchangePost("/api/admin/dishes/" + dishId + "/sale-status", adminToken,
                Map.of("storeId", storeId, "saleStatus", "ON_SALE", "inventoryStatus", "AVAILABLE")).getStatusCode()).isEqualTo(HttpStatus.OK);

        Map<String, Object> order = createOrder("pc-workbench-order");
        List<Map<String, Object>> works = bodyList(get("/api/admin/work-orders?status=PENDING", adminToken));
        Map<String, Object> work = works.stream().filter(item -> order.get("id").toString().equals(item.get("order_id").toString())).findFirst().orElseThrow();
        Map<String, Object> accepted = post("/api/admin/work-orders/" + work.get("id") + "/accept", adminToken, Map.of("version", work.get("version")));
        Map<String, Object> completed = post("/api/admin/work-orders/" + work.get("id") + "/complete", adminToken, Map.of("version", accepted.get("version")));
        assertThat(completed.get("status")).isEqualTo("COMPLETED");
        assertThat(json.convertValue(get("/api/c/orders/" + order.get("id"), customerToken).getBody(), Map.class).get("status")).isEqualTo("COMPLETED");

        UUID candidateId = jdbc.queryForObject("SELECT id FROM app_user WHERE account='xiaolin'", UUID.class);
        UUID groupId = jdbc.queryForObject("SELECT group_id FROM group_member WHERE user_id=? ORDER BY group_id LIMIT 1", UUID.class, candidateId);
        Map<String, Object> route = Map.of("storeId", storeId, "name", "分类绑定测试", "priority", 200, "categoryId", categoryId,
                "isDefault", false, "groupId", groupId, "candidateUserIds", List.of(candidateId));
        ResponseEntity<Map> published = exchangePost("/api/admin/workflows", adminToken, route);
        assertThat(published.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> workflows = bodyList(get("/api/admin/workflows", adminToken));
        assertThat(workflows).anyMatch(item -> "分类绑定测试".equals(item.get("name")) && ((Map<?, ?>) item.get("rules")).get("categoryId").toString().equals(categoryId.toString()));
    }

    @Test @Order(7)
    void adminSoftDeleteOperations() {
        Map<String, Object> store = exchangePost("/api/admin/stores", adminToken, Map.of("name", "待删除店铺", "status", "OPEN")).getBody();
        assertThat(exchangeDelete("/api/admin/stores/" + store.get("id"), adminToken).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(bodyList(get("/api/admin/stores", adminToken))).noneMatch(item -> store.get("id").toString().equals(item.get("id").toString()));

        Map<String, Object> category = exchangePost("/api/admin/categories", adminToken, Map.of("name", "待删除分类", "sortNo", 999, "status", "ACTIVE")).getBody();
        assertThat(exchangeDelete("/api/admin/categories/" + category.get("id"), adminToken).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(bodyList(get("/api/admin/categories", adminToken))).noneMatch(item -> category.get("id").toString().equals(item.get("id").toString()));

        UUID categoryId = jdbc.queryForObject("SELECT category_id FROM dish WHERE id=?", UUID.class, dishId);
        Map<String, Object> createdDish = exchangePost("/api/admin/dishes", adminToken, Map.of("storeId", storeId, "categoryId", categoryId, "name", "待删除菜品", "skuName", "标准份", "price", 100, "steps", List.of(Map.of("title", "制作", "instruction", "完成制作", "durationSeconds", 10)))).getBody();
        assertThat(exchangeDelete("/api/admin/dishes/" + createdDish.get("id"), adminToken).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(bodyList(get("/api/admin/stores/" + storeId + "/menu", adminToken))).noneMatch(item -> createdDish.get("id").toString().equals(item.get("id").toString()));

        UUID roleId = jdbc.queryForObject("SELECT id FROM role WHERE code='HANDLER'", UUID.class);
        Map<String, Object> user = exchangePost("/api/admin/users", adminToken, Map.of("account", "delete_test", "name", "待删除用户", "password", "demo123", "roleId", roleId, "storeIds", List.of(storeId), "groupIds", List.of())).getBody();
        assertThat(exchangeDelete("/api/admin/users/" + user.get("id"), adminToken).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(bodyList(get("/api/admin/users", adminToken))).noneMatch(item -> user.get("id").toString().equals(item.get("id").toString()));

        UUID groupMemberId = jdbc.queryForObject("SELECT id FROM app_user WHERE account='xiaolin'", UUID.class);
        Map<String, Object> group = exchangePost("/api/admin/handling-groups", adminToken, Map.of("storeId", storeId, "name", "待删除处理组", "terminalTypes", List.of("PC"), "memberIds", List.of(groupMemberId))).getBody();
        Map<String, Object> queriedGroup = bodyList(get("/api/admin/handling-groups", adminToken)).stream().filter(item -> group.get("id").toString().equals(item.get("id").toString())).findFirst().orElseThrow();
        assertThat((List<?>) queriedGroup.get("member_ids")).anyMatch(value -> groupMemberId.toString().equals(value.toString()));
        assertThat(exchangePut("/api/admin/handling-groups/" + group.get("id"), adminToken, Map.of("storeId", storeId, "name", "待删除处理组", "terminalTypes", List.of("PC"), "memberIds", List.of())).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(exchangeDelete("/api/admin/handling-groups/" + group.get("id"), adminToken).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(bodyList(get("/api/admin/handling-groups", adminToken))).noneMatch(item -> group.get("id").toString().equals(item.get("id").toString()));

        Map<String, Object> workflow = bodyList(get("/api/admin/workflows", adminToken)).stream().filter(item -> "分类绑定测试".equals(item.get("name"))).findFirst().orElseThrow();
        assertThat(exchangeDelete("/api/admin/workflows/" + workflow.get("id"), adminToken).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(bodyList(get("/api/admin/workflows", adminToken))).noneMatch(item -> workflow.get("id").toString().equals(item.get("id").toString()));
    }

    @Test @Order(8)
    void newOrdersUseOnlyCurrentWorkflowVersion() throws Exception {
        UUID workflowId = jdbc.queryForObject("""
                SELECT w.id FROM workflow w JOIN workflow_version wv ON wv.workflow_id=w.id AND wv.version_no=w.current_version
                WHERE w.store_id=? AND w.status='PUBLISHED' AND (wv.rules->>'default')::boolean=true LIMIT 1
                """, UUID.class, storeId);
        UUID groupId = jdbc.queryForObject("SELECT group_id FROM group_member gm JOIN app_user u ON u.id=gm.user_id WHERE u.account='xiaolin' LIMIT 1", UUID.class);
        UUID candidateId = jdbc.queryForObject("SELECT id FROM app_user WHERE account='xiaolin'", UUID.class);
        Integer nextVersion = jdbc.queryForObject("SELECT current_version+1 FROM workflow WHERE id=?", Integer.class, workflowId);
        UUID versionId = UUID.randomUUID();
        String rules = json.writeValueAsString(Map.of("default", true, "categoryId", "", "groupId", groupId, "candidateUserIds", List.of(candidateId), "orderTypes", List.of("DINE_IN", "PICKUP"), "minAmount", 0, "maxAmount", Integer.MAX_VALUE));
        jdbc.update("INSERT INTO workflow_version(id,tenant_id,workflow_id,version_no,priority,rules,status,effective_at,published_at) SELECT ?,tenant_id,id,?,999,CAST(? AS jsonb),'PUBLISHED',now(),now() FROM workflow WHERE id=?", versionId, nextVersion, rules, workflowId);
        jdbc.update("UPDATE workflow SET current_version=? WHERE id=?", nextVersion, workflowId);

        Map<String, Object> order = createOrder("current-workflow-version");
        UUID routedVersion = jdbc.queryForObject("SELECT workflow_version_id FROM work_order WHERE order_id=? AND status='PENDING'", UUID.class, UUID.fromString(order.get("id").toString()));
        UUID routedCandidate = jdbc.queryForObject("SELECT target_id FROM work_order_candidate WHERE work_order_id=(SELECT id FROM work_order WHERE order_id=? AND status='PENDING')", UUID.class, UUID.fromString(order.get("id").toString()));
        assertThat(routedVersion).isEqualTo(versionId);
        assertThat(routedCandidate).isEqualTo(candidateId);
    }

    private Map<String, Object> login(String account, String password) { return http.postForObject(url("/api/auth/login"), Map.of("account", account, "password", password, "deviceId", "test"), Map.class); }
    private ResponseEntity<Object> get(String path, String token) { return http.exchange(url(path), HttpMethod.GET, new HttpEntity<>(bearer(token)), Object.class); }
    private ResponseEntity<Map> exchangePost(String path, String token, Object body) { return http.exchange(url(path), HttpMethod.POST, new HttpEntity<>(body, bearer(token)), Map.class); }
    private ResponseEntity<Map> exchangePut(String path, String token, Object body) { return http.exchange(url(path), HttpMethod.PUT, new HttpEntity<>(body, bearer(token)), Map.class); }
    private ResponseEntity<Map> exchangeDelete(String path, String token) { return http.exchange(url(path), HttpMethod.DELETE, new HttpEntity<>(bearer(token)), Map.class); }
    private Map<String, Object> post(String path, String token, Object body) { return exchangePost(path, token, body).getBody(); }
    private Map<String, Object> createOrder(String key) {
        Map<String, Object> payload = Map.of("storeId", storeId, "orderType", "PICKUP", "note", "治理集成测试", "items", List.of(Map.of("skuId", skuId, "quantity", 1)));
        HttpHeaders headers = bearer(customerToken); headers.set("Idempotency-Key", key);
        return http.exchange(url("/api/c/orders"), HttpMethod.POST, new HttpEntity<>(payload, headers), Map.class).getBody();
    }
    private Map<String, Object> workForOrder(String token, String expectedOrderId) {
        return bodyList(get("/api/b/work-orders", token)).stream().filter(item -> expectedOrderId.equals(item.get("order_id").toString())).findFirst().orElseThrow();
    }
    private HttpHeaders bearer(String token) { HttpHeaders headers = new HttpHeaders(); headers.setBearerAuth(token); headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON); return headers; }
    private List<Map<String, Object>> bodyList(ResponseEntity<Object> response) { try { return json.convertValue(response.getBody(), List.class); } catch (Exception ignored) { return List.of(); } }
    private String url(String path) { return "http://127.0.0.1:" + port + path; }
}
