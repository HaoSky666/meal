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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/admin") @PreAuthorize("hasAuthority('PERM_ORDER_MANAGE')")
public class OrderGovernanceController {
    private final JdbcTemplate jdbc; private final ObjectMapper json;
    public OrderGovernanceController(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc=jdbc; this.json=json; }

    @PostMapping("/orders/{id}/cancel") @Transactional
    Map<String,Object> cancel(@AuthenticationPrincipal MealPrincipal principal, @PathVariable UUID id, @RequestBody ReasonRequest request) {
        if (request.reason()==null || request.reason().isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST,"REASON_REQUIRED","取消原因不能为空");
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT status,customer_id FROM customer_order WHERE id=? AND tenant_id=? FOR UPDATE",id,principal.tenantId());
        if(rows.isEmpty() || List.of("COMPLETED","CANCELED").contains(rows.getFirst().get("status"))) throw new ApiException(HttpStatus.CONFLICT,"INVALID_STATUS","当前订单不能取消");
        String from=rows.getFirst().get("status").toString(); jdbc.update("UPDATE customer_order SET status='CANCELED',version=version+1,updated_at=now() WHERE id=?",id); jdbc.update("UPDATE work_order SET status='CANCELED',version=version+1 WHERE order_id=? AND status NOT IN ('COMPLETED','CANCELED')",id);
        history(principal,id,from,"CANCELED",request.reason()); event(principal,id,"ORDER_CANCELED",Map.of("orderId",id,"reason",request.reason())); return Map.of("id",id,"status","CANCELED");
    }

    @PostMapping("/work-orders/{id}/restore") @Transactional
    Map<String,Object> restore(@AuthenticationPrincipal MealPrincipal principal,@PathVariable UUID id) {
        int changed=jdbc.update("UPDATE work_order SET status='PROCESSING',exception_reason=NULL,version=version+1 WHERE id=? AND tenant_id=? AND status='EXCEPTION'",id,principal.tenantId()); if(changed==0) throw new ApiException(HttpStatus.CONFLICT,"INVALID_STATUS","只有异常工单可以恢复");
        UUID order=jdbc.queryForObject("SELECT order_id FROM work_order WHERE id=?",UUID.class,id); String from=jdbc.queryForObject("SELECT status FROM customer_order WHERE id=?",String.class,order); jdbc.update("UPDATE customer_order SET status='PROCESSING',updated_at=now() WHERE id=?",order); history(principal,order,from,"PROCESSING","管理员恢复异常工单"); event(principal,id,"WORK_ORDER_RESTORED",Map.of("workOrderId",id,"orderId",order)); return Map.of("id",id,"status","PROCESSING");
    }

    @PostMapping("/orders/{id}/reroute") @Transactional
    Map<String,Object> reroute(@AuthenticationPrincipal MealPrincipal principal,@PathVariable UUID id,@RequestBody RerouteRequest request) {
        List<Map<String,Object>> orders=jdbc.queryForList("SELECT status,store_id FROM customer_order WHERE id=? AND tenant_id=? FOR UPDATE",id,principal.tenantId());
        if(orders.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND,"NOT_FOUND","订单不存在");
        String status=orders.getFirst().get("status").toString();
        if(!List.of("PENDING_ACCEPTANCE","EXCEPTION","ROUTING_FAILED").contains(status)) throw new ApiException(HttpStatus.CONFLICT,"INVALID_STATUS","当前订单不能重新路由");
        if(request.candidateUserIds()==null || request.candidateUserIds().isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST,"CANDIDATE_REQUIRED","至少选择一个候选处理人");
        UUID store=(UUID)orders.getFirst().get("store_id");
        Integer groupCount=jdbc.queryForObject("SELECT count(*) FROM handling_group WHERE id=? AND tenant_id=? AND store_id=?",Integer.class,request.groupId(),principal.tenantId(),store);
        if(groupCount==null || groupCount==0) throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_GROUP","处理组不属于当前订单门店");
        for(UUID candidate:request.candidateUserIds()) {
            Integer memberCount=jdbc.queryForObject("SELECT count(*) FROM group_member gm JOIN app_user u ON u.id=gm.user_id WHERE gm.group_id=? AND u.id=? AND u.tenant_id=? AND u.status='ACTIVE'",Integer.class,request.groupId(),candidate,principal.tenantId());
            if(memberCount==null || memberCount==0) throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_CANDIDATE","候选处理人必须是所选处理组的活跃成员");
        }
        jdbc.update("UPDATE work_order SET status='CANCELED',required=false,version=version+1 WHERE order_id=? AND status IN ('PENDING','EXCEPTION')",id); UUID work=UUID.randomUUID();
        jdbc.update("INSERT INTO work_order(id,tenant_id,store_id,order_id,group_id,status) VALUES (?,?,?,?,?,'PENDING')",work,principal.tenantId(),store,id,request.groupId()); request.candidateUserIds().forEach(user->jdbc.update("INSERT INTO work_order_candidate(work_order_id,target_type,target_id) VALUES (?,'USER',?)",work,user));
        jdbc.update("INSERT INTO work_order_item(work_order_id,order_item_id,quantity) SELECT ?,id,quantity FROM order_item WHERE order_id=?",work,id); jdbc.update("INSERT INTO route_record(tenant_id,order_id,work_order_id,rule_id,targets,reason) VALUES (?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb))",principal.tenantId(),id,work,"ADMIN_REROUTE",toJson(request.candidateUserIds()),toJson(Map.of("operatorId",principal.userId(),"reason",request.reason())));
        jdbc.update("UPDATE customer_order SET status='PENDING_ACCEPTANCE',updated_at=now() WHERE id=?",id); history(principal,id,status,"PENDING_ACCEPTANCE",request.reason()); event(principal,work,"WORK_ORDER_CREATED",Map.of("workOrderId",work,"orderId",id,"candidateIds",request.candidateUserIds())); return Map.of("orderId",id,"workOrderId",work,"status","PENDING_ACCEPTANCE");
    }
    private void history(MealPrincipal p,UUID order,String from,String to,String reason){jdbc.update("INSERT INTO order_status_history(tenant_id,order_id,from_status,to_status,operator_id,reason) VALUES (?,?,?,?,?,?)",p.tenantId(),order,from,to,p.userId(),reason);}
    private void event(MealPrincipal p,UUID target,String type,Object payload){jdbc.update("INSERT INTO outbox_event(tenant_id,aggregate_id,event_type,payload,status) VALUES (?,?,?,CAST(? AS jsonb),'PENDING')",p.tenantId(),target,type,toJson(payload));}
    private String toJson(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException(e);}}
    public record ReasonRequest(String reason){}
    public record RerouteRequest(UUID groupId,List<UUID> candidateUserIds,String reason){public RerouteRequest{reason=reason==null?"管理员人工重路由":reason;}}
}
