package com.haosky.meal.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haosky.meal.security.MealPrincipal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController @RequestMapping("/api/admin")
public class AdminQueryController {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public AdminQueryController(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc = jdbc; this.json = json; }

    @GetMapping("/dashboard") @PreAuthorize("hasAuthority('PERM_MONITOR_VIEW')")
    Map<String, Object> dashboard(@AuthenticationPrincipal MealPrincipal principal) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("orders", stats("SELECT status,count(*) total FROM customer_order WHERE tenant_id=? GROUP BY status", principal));
        result.put("workOrders", stats("SELECT status,count(*) total FROM work_order WHERE tenant_id=? GROUP BY status", principal));
        result.put("outbox", stats("SELECT status,count(*) total FROM outbox_event WHERE tenant_id=? GROUP BY status", principal));
        result.put("activeSessions", jdbc.queryForObject("SELECT count(*) FROM refresh_session WHERE tenant_id=? AND revoked_at IS NULL AND expires_at>now()", Integer.class, principal.tenantId()));
        result.put("auditCount", jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id=?", Integer.class, principal.tenantId()));
        return result;
    }

    @GetMapping("/orders") @PreAuthorize("hasAuthority('PERM_ORDER_MANAGE')")
    List<Map<String, Object>> orders(@AuthenticationPrincipal MealPrincipal principal) {
        return jdbc.queryForList("""
                SELECT o.id,o.order_no,o.store_id,s.name store_name,o.customer_id,u.name customer_name,
                       o.order_type,o.note,o.status,o.total_amount,o.created_at,o.updated_at
                FROM customer_order o JOIN store s ON s.id=o.store_id JOIN app_user u ON u.id=o.customer_id
                WHERE o.tenant_id=? ORDER BY o.created_at DESC LIMIT 500
                """, principal.tenantId());
    }

    @GetMapping("/users") @PreAuthorize("hasAuthority('PERM_USER_MANAGE')")
    List<Map<String, Object>> users(@AuthenticationPrincipal MealPrincipal principal) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT u.id,u.account,u.name,u.mobile,u.user_type,u.status,u.role_id,r.name role_name,r.data_scope,
                  COALESCE((SELECT jsonb_agg(gm.group_id) FROM group_member gm WHERE gm.user_id=u.id),'[]'::jsonb)::text group_ids,
                  COALESCE((SELECT jsonb_agg(us.store_id) FROM user_store us WHERE us.user_id=u.id),'[]'::jsonb)::text store_ids
                FROM app_user u JOIN role r ON r.id=u.role_id WHERE u.tenant_id=? AND u.status<>'DELETED' ORDER BY u.created_at
                """, principal.tenantId());
        parseJsonRows(rows, "group_ids");
        return parseJsonRows(rows, "store_ids");
    }

    @GetMapping("/roles") @PreAuthorize("hasAuthority('PERM_ROLE_MANAGE')")
    List<Map<String, Object>> roles(@AuthenticationPrincipal MealPrincipal principal) { return parseJsonRows(jdbc.queryForList("SELECT id,code,name,permissions::text,data_scope FROM role WHERE tenant_id=? ORDER BY name", principal.tenantId()), "permissions"); }

    @GetMapping("/handling-groups") @PreAuthorize("hasAnyAuthority('PERM_USER_MANAGE','PERM_WORKFLOW_MANAGE')")
    List<Map<String, Object>> groups(@AuthenticationPrincipal MealPrincipal principal) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT g.id,g.store_id,g.name,g.terminal_types::text,g.status,
                  COALESCE((SELECT jsonb_agg(gm.user_id) FROM group_member gm WHERE gm.group_id=g.id),'[]'::jsonb)::text member_ids
                FROM handling_group g WHERE g.tenant_id=? AND g.status<>'DELETED' ORDER BY g.name
                """, principal.tenantId());
        parseJsonRows(rows, "terminal_types");
        return parseJsonRows(rows, "member_ids");
    }

    @GetMapping("/workflows") @PreAuthorize("hasAuthority('PERM_WORKFLOW_MANAGE')")
    List<Map<String, Object>> workflows(@AuthenticationPrincipal MealPrincipal principal) { return parseJsonRows(jdbc.queryForList("SELECT w.id,w.store_id,w.name,w.status,w.current_version,wv.priority,wv.rules::text,wv.published_at FROM workflow w LEFT JOIN workflow_version wv ON wv.workflow_id=w.id AND wv.version_no=w.current_version WHERE w.tenant_id=? AND w.status<>'DELETED' ORDER BY w.name", principal.tenantId()), "rules"); }

    @GetMapping("/outbox") @PreAuthorize("hasAuthority('PERM_MONITOR_VIEW')")
    List<Map<String, Object>> outbox(@AuthenticationPrincipal MealPrincipal principal) { return parseJsonRows(jdbc.queryForList("SELECT id,aggregate_id,event_type,payload::text,status,retry_count,next_retry_at,created_at,published_at FROM outbox_event WHERE tenant_id=? ORDER BY created_at DESC LIMIT 500", principal.tenantId()), "payload"); }

    @GetMapping("/notification-logs") @PreAuthorize("hasAuthority('PERM_MONITOR_VIEW')")
    List<Map<String, Object>> notifications(@AuthenticationPrincipal MealPrincipal principal) { return jdbc.queryForList("SELECT id,event_id,channel,receiver_id,status,error_message,retry_count,created_at FROM notification_log WHERE tenant_id=? ORDER BY id DESC LIMIT 500", principal.tenantId()); }

    @GetMapping("/audit-logs") @PreAuthorize("hasAuthority('PERM_AUDIT_VIEW')")
    List<Map<String, Object>> audits(@AuthenticationPrincipal MealPrincipal principal) { return jdbc.queryForList("SELECT id,operator_id,action,target_type,target_id,ip,device,created_at FROM audit_log WHERE tenant_id=? ORDER BY id DESC LIMIT 500", principal.tenantId()); }

    private Map<String, Integer> stats(String sql, MealPrincipal principal) {
        Map<String, Integer> result = new LinkedHashMap<>();
        jdbc.queryForList(sql, principal.tenantId()).forEach(row -> result.put(row.get("status").toString(), ((Number) row.get("total")).intValue()));
        return result;
    }
    private List<Map<String, Object>> parseJsonRows(List<Map<String, Object>> rows, String key) {
        rows.forEach(row -> { try { row.put(key, json.readValue((String) row.get(key), Object.class)); } catch (Exception exception) { throw new IllegalStateException(exception); } });
        return rows;
    }
}
