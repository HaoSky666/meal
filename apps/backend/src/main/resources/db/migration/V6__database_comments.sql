-- 数据库中文备注：表 + 字段（便于运维与开发查看）

-- ===== 租户与组织 =====
COMMENT ON TABLE tenant IS '租户';
COMMENT ON COLUMN tenant.id IS '主键';
COMMENT ON COLUMN tenant.name IS '租户名称';
COMMENT ON COLUMN tenant.status IS '状态：ACTIVE 启用 / DISABLED 停用';
COMMENT ON COLUMN tenant.created_at IS '创建时间';

COMMENT ON TABLE store IS '门店';
COMMENT ON COLUMN store.id IS '主键';
COMMENT ON COLUMN store.tenant_id IS '所属租户';
COMMENT ON COLUMN store.name IS '门店名称';
COMMENT ON COLUMN store.status IS '状态：OPEN 营业 / CLOSED 关闭 / DELETED 已删除（软删）';
COMMENT ON COLUMN store.business_hours IS '营业时间 JSON：{"start":"06:00","end":"23:00"}';
COMMENT ON COLUMN store.contact IS '联系方式';
COMMENT ON COLUMN store.pickup_note IS '取餐须知';
COMMENT ON COLUMN store.timezone IS '时区，默认 Asia/Shanghai';

COMMENT ON TABLE role IS '角色';
COMMENT ON COLUMN role.id IS '主键';
COMMENT ON COLUMN role.tenant_id IS '所属租户';
COMMENT ON COLUMN role.code IS '角色编码（租户内唯一）';
COMMENT ON COLUMN role.name IS '角色名称';
COMMENT ON COLUMN role.permissions IS '权限集合 JSON 数组，如 ["PERM_USER_MANAGE"]';
COMMENT ON COLUMN role.data_scope IS '数据范围';

COMMENT ON TABLE app_user IS '用户（管理员/员工/顾客）';
COMMENT ON COLUMN app_user.id IS '主键';
COMMENT ON COLUMN app_user.tenant_id IS '所属租户';
COMMENT ON COLUMN app_user.account IS '登录账号（租户内唯一）';
COMMENT ON COLUMN app_user.mobile IS '手机号';
COMMENT ON COLUMN app_user.name IS '姓名/昵称';
COMMENT ON COLUMN app_user.password_hash IS '密码哈希（BCrypt，$2 开头）';
COMMENT ON COLUMN app_user.user_type IS '用户类型：ADMIN 管理员 / MERCHANT 商家 / CUSTOMER 顾客';
COMMENT ON COLUMN app_user.role_id IS '角色';
COMMENT ON COLUMN app_user.status IS '状态：ACTIVE 正常 / DISABLED 停用 / DELETED 已删除（软删）';
COMMENT ON COLUMN app_user.created_at IS '创建时间';
COMMENT ON COLUMN app_user.updated_at IS '更新时间';

COMMENT ON TABLE user_store IS '用户-门店授权关系（员工可管辖的门店）';
COMMENT ON COLUMN user_store.user_id IS '用户';
COMMENT ON COLUMN user_store.store_id IS '门店';

COMMENT ON TABLE handling_group IS '处理组（接单/出餐班组）';
COMMENT ON COLUMN handling_group.id IS '主键';
COMMENT ON COLUMN handling_group.tenant_id IS '所属租户';
COMMENT ON COLUMN handling_group.store_id IS '所属门店';
COMMENT ON COLUMN handling_group.name IS '处理组名称';
COMMENT ON COLUMN handling_group.terminal_types IS '适配终端类型 JSON 数组：ANDROID_B / PC';
COMMENT ON COLUMN handling_group.status IS '状态：ACTIVE 启用 / DELETED 已删除（软删）';

COMMENT ON TABLE group_member IS '处理组成员关系';
COMMENT ON COLUMN group_member.group_id IS '处理组';
COMMENT ON COLUMN group_member.user_id IS '组内用户';

-- ===== 设备与会话 =====
COMMENT ON TABLE device IS '终端设备注册信息';
COMMENT ON COLUMN device.id IS '主键';
COMMENT ON COLUMN device.tenant_id IS '所属租户';
COMMENT ON COLUMN device.user_id IS '绑定用户';
COMMENT ON COLUMN device.app_type IS '应用类型：CUSTOMER 顾客端 / MERCHANT 商家端';
COMMENT ON COLUMN device.device_id IS '设备唯一标识';
COMMENT ON COLUMN device.push_channel IS '推送渠道';
COMMENT ON COLUMN device.push_token IS '推送令牌';
COMMENT ON COLUMN device.status IS '状态：ACTIVE 正常 / DISABLED 停用';
COMMENT ON COLUMN device.last_seen_at IS '最近在线时间';

COMMENT ON TABLE refresh_session IS '刷新令牌会话';
COMMENT ON COLUMN refresh_session.id IS '主键';
COMMENT ON COLUMN refresh_session.tenant_id IS '所属租户';
COMMENT ON COLUMN refresh_session.user_id IS '所属用户';
COMMENT ON COLUMN refresh_session.token_hash IS '刷新令牌哈希（SHA-256，唯一）';
COMMENT ON COLUMN refresh_session.expires_at IS '过期时间';
COMMENT ON COLUMN refresh_session.revoked_at IS '吊销时间（非空表示已吊销）';
COMMENT ON COLUMN refresh_session.device_id IS '登录设备标识';
COMMENT ON COLUMN refresh_session.created_at IS '创建时间';

-- ===== 菜品目录 =====
COMMENT ON TABLE dish_category IS '菜品分类';
COMMENT ON COLUMN dish_category.id IS '主键';
COMMENT ON COLUMN dish_category.tenant_id IS '所属租户';
COMMENT ON COLUMN dish_category.name IS '分类名称';
COMMENT ON COLUMN dish_category.sort_no IS '排序号（越小越靠前）';
COMMENT ON COLUMN dish_category.display_periods IS '展示时段 JSON 数组';
COMMENT ON COLUMN dish_category.status IS '状态：ACTIVE 启用 / DELETED 已删除（软删）';

COMMENT ON TABLE dish IS '菜品';
COMMENT ON COLUMN dish.id IS '主键';
COMMENT ON COLUMN dish.tenant_id IS '所属租户';
COMMENT ON COLUMN dish.category_id IS '所属分类';
COMMENT ON COLUMN dish.name IS '菜品名称';
COMMENT ON COLUMN dish.description IS '菜品描述';
COMMENT ON COLUMN dish.image_url IS '菜品图片地址';
COMMENT ON COLUMN dish.status IS '状态：ON_SALE 在售 / OFF_SALE 下架 / DELETED 已删除（软删）';
COMMENT ON COLUMN dish.updated_at IS '更新时间';

COMMENT ON TABLE dish_sku IS '菜品规格（SKU）';
COMMENT ON COLUMN dish_sku.id IS '主键';
COMMENT ON COLUMN dish_sku.tenant_id IS '所属租户';
COMMENT ON COLUMN dish_sku.dish_id IS '所属菜品';
COMMENT ON COLUMN dish_sku.name IS '规格名称';
COMMENT ON COLUMN dish_sku.spec IS '规格属性 JSON';
COMMENT ON COLUMN dish_sku.price IS '价格（单位：分）';
COMMENT ON COLUMN dish_sku.status IS '状态：ACTIVE 启用 / DISABLED 停用';

COMMENT ON TABLE recipe_version IS '菜品做法（制作步骤）已发布版本';
COMMENT ON COLUMN recipe_version.id IS '主键';
COMMENT ON COLUMN recipe_version.tenant_id IS '所属租户';
COMMENT ON COLUMN recipe_version.dish_id IS '所属菜品';
COMMENT ON COLUMN recipe_version.version_no IS '版本号（同一菜品内递增）';
COMMENT ON COLUMN recipe_version.status IS '状态';
COMMENT ON COLUMN recipe_version.published_at IS '发布时间';
COMMENT ON COLUMN recipe_version.created_by IS '发布人';
COMMENT ON COLUMN recipe_version.description IS '做法描述';
COMMENT ON COLUMN recipe_version.ingredients IS '原料清单 JSON 数组';
COMMENT ON COLUMN recipe_version.tips IS '制作要点/小贴士';

COMMENT ON TABLE recipe_step IS '做法步骤（按版本）';
COMMENT ON COLUMN recipe_step.id IS '主键';
COMMENT ON COLUMN recipe_step.tenant_id IS '所属租户';
COMMENT ON COLUMN recipe_step.recipe_version_id IS '所属做法版本';
COMMENT ON COLUMN recipe_step.step_no IS '步骤序号（从 1 开始）';
COMMENT ON COLUMN recipe_step.title IS '步骤标题';
COMMENT ON COLUMN recipe_step.instruction IS '步骤说明';
COMMENT ON COLUMN recipe_step.duration_seconds IS '建议用时（秒）';
COMMENT ON COLUMN recipe_step.media_url IS '步骤配图/视频地址';

COMMENT ON TABLE recipe_draft IS '做法草稿（发布前的暂存）';
COMMENT ON COLUMN recipe_draft.tenant_id IS '所属租户（联合主键之一）';
COMMENT ON COLUMN recipe_draft.dish_id IS '所属菜品（联合主键之一）';
COMMENT ON COLUMN recipe_draft.steps IS '草稿步骤 JSON 数组';
COMMENT ON COLUMN recipe_draft.updated_by IS '最后编辑人';
COMMENT ON COLUMN recipe_draft.updated_at IS '最后编辑时间';
COMMENT ON COLUMN recipe_draft.description IS '做法描述';
COMMENT ON COLUMN recipe_draft.ingredients IS '原料清单 JSON 数组';
COMMENT ON COLUMN recipe_draft.tips IS '制作要点/小贴士';

COMMENT ON TABLE store_dish IS '门店-菜品上架关系及门店级售价/库存';
COMMENT ON COLUMN store_dish.store_id IS '门店（联合主键之一）';
COMMENT ON COLUMN store_dish.dish_id IS '菜品（联合主键之一）';
COMMENT ON COLUMN store_dish.price_override IS '门店覆盖价（分），空则用 SKU 默认价';
COMMENT ON COLUMN store_dish.sale_status IS '销售状态：ON_SALE 在售 / OFF_SALE 下架';
COMMENT ON COLUMN store_dish.inventory_status IS '库存状态：AVAILABLE 有货 / SOLD_OUT 售罄';

-- ===== 流程与工单 =====
COMMENT ON TABLE workflow IS '路由规则（工单分配流程）';
COMMENT ON COLUMN workflow.id IS '主键';
COMMENT ON COLUMN workflow.tenant_id IS '所属租户';
COMMENT ON COLUMN workflow.store_id IS '适用门店';
COMMENT ON COLUMN workflow.name IS '规则名称';
COMMENT ON COLUMN workflow.status IS '状态：DRAFT 草稿 / PUBLISHED 已发布 / DELETED 已删除（软删）';
COMMENT ON COLUMN workflow.current_version IS '当前已发布版本号';
COMMENT ON COLUMN workflow.created_at IS '创建时间';

COMMENT ON TABLE workflow_version IS '路由规则版本（每次发布生成一版）';
COMMENT ON COLUMN workflow_version.id IS '主键';
COMMENT ON COLUMN workflow_version.tenant_id IS '所属租户';
COMMENT ON COLUMN workflow_version.workflow_id IS '所属规则';
COMMENT ON COLUMN workflow_version.version_no IS '版本号';
COMMENT ON COLUMN workflow_version.priority IS '优先级（越大越优先）';
COMMENT ON COLUMN workflow_version.rules IS '规则内容 JSON（含 groupId、candidateUserIds 等）';
COMMENT ON COLUMN workflow_version.status IS '状态';
COMMENT ON COLUMN workflow_version.effective_at IS '生效时间';
COMMENT ON COLUMN workflow_version.published_at IS '发布时间';
COMMENT ON COLUMN workflow_version.created_by IS '发布人';

COMMENT ON TABLE work_order IS '工单（制作任务）';
COMMENT ON COLUMN work_order.id IS '主键';
COMMENT ON COLUMN work_order.tenant_id IS '所属租户';
COMMENT ON COLUMN work_order.store_id IS '所属门店';
COMMENT ON COLUMN work_order.order_id IS '来源订单';
COMMENT ON COLUMN work_order.workflow_version_id IS '命中的路由规则版本';
COMMENT ON COLUMN work_order.group_id IS '分配到的处理组';
COMMENT ON COLUMN work_order.assignee_id IS '当前接单人';
COMMENT ON COLUMN work_order.status IS '工单状态（待接收/已接收/已完成/异常等）';
COMMENT ON COLUMN work_order.required IS '是否必做工单';
COMMENT ON COLUMN work_order.version IS '乐观锁版本号（并发操作校验用）';
COMMENT ON COLUMN work_order.accepted_at IS '接收时间';
COMMENT ON COLUMN work_order.completed_at IS '完成时间';
COMMENT ON COLUMN work_order.exception_reason IS '异常原因说明';
COMMENT ON COLUMN work_order.created_at IS '创建时间';

COMMENT ON TABLE work_order_candidate IS '工单候选处理人/处理组';
COMMENT ON COLUMN work_order_candidate.work_order_id IS '工单（联合主键之一）';
COMMENT ON COLUMN work_order_candidate.target_type IS '候选类型：USER 用户 / GROUP 处理组';
COMMENT ON COLUMN work_order_candidate.target_id IS '候选对象 ID';

COMMENT ON TABLE work_order_item IS '工单-订单项明细（本工单需制作的菜品项）';
COMMENT ON COLUMN work_order_item.work_order_id IS '工单（联合主键之一）';
COMMENT ON COLUMN work_order_item.order_item_id IS '订单明细项';
COMMENT ON COLUMN work_order_item.quantity IS '数量';

-- ===== 订单 =====
COMMENT ON TABLE customer_order IS '顾客订单';
COMMENT ON COLUMN customer_order.id IS '主键';
COMMENT ON COLUMN customer_order.order_no IS '业务订单号（全局唯一）';
COMMENT ON COLUMN customer_order.tenant_id IS '所属租户';
COMMENT ON COLUMN customer_order.store_id IS '下单门店';
COMMENT ON COLUMN customer_order.customer_id IS '下单顾客';
COMMENT ON COLUMN customer_order.order_type IS '订单类型：DINE_IN 堂食 / PICKUP 自取';
COMMENT ON COLUMN customer_order.source IS '下单来源渠道';
COMMENT ON COLUMN customer_order.note IS '订单备注';
COMMENT ON COLUMN customer_order.status IS '订单状态（新建/已完成/已取消等）';
COMMENT ON COLUMN customer_order.total_amount IS '订单总金额（单位：分）';
COMMENT ON COLUMN customer_order.idempotency_key IS '幂等键（同一顾客重复提交防重）';
COMMENT ON COLUMN customer_order.version IS '乐观锁版本号';
COMMENT ON COLUMN customer_order.created_at IS '创建时间';
COMMENT ON COLUMN customer_order.updated_at IS '更新时间';

COMMENT ON TABLE order_item IS '订单明细（所点菜品项）';
COMMENT ON COLUMN order_item.id IS '主键';
COMMENT ON COLUMN order_item.tenant_id IS '所属租户';
COMMENT ON COLUMN order_item.order_id IS '所属订单';
COMMENT ON COLUMN order_item.dish_id IS '菜品';
COMMENT ON COLUMN order_item.sku_id IS '菜品规格';
COMMENT ON COLUMN order_item.quantity IS '数量';
COMMENT ON COLUMN order_item.unit_price IS '成交单价（单位：分）';
COMMENT ON COLUMN order_item.snapshot IS '下单时菜品快照 JSON';
COMMENT ON COLUMN order_item.recipe_snapshot IS '下单时做法快照 JSON（供工单制作参考）';

COMMENT ON TABLE order_status_history IS '订单状态流转历史';
COMMENT ON COLUMN order_status_history.id IS '主键（自增）';
COMMENT ON COLUMN order_status_history.tenant_id IS '所属租户';
COMMENT ON COLUMN order_status_history.order_id IS '所属订单';
COMMENT ON COLUMN order_status_history.from_status IS '原状态';
COMMENT ON COLUMN order_status_history.to_status IS '目标状态';
COMMENT ON COLUMN order_status_history.operator_id IS '操作人（空表示系统触发）';
COMMENT ON COLUMN order_status_history.reason IS '变更原因（如取消理由）';
COMMENT ON COLUMN order_status_history.created_at IS '创建时间';

COMMENT ON TABLE route_record IS '路由命中记录（订单如何被分配到工单）';
COMMENT ON COLUMN route_record.id IS '主键（自增）';
COMMENT ON COLUMN route_record.tenant_id IS '所属租户';
COMMENT ON COLUMN route_record.order_id IS '来源订单';
COMMENT ON COLUMN route_record.work_order_id IS '生成的工单';
COMMENT ON COLUMN route_record.workflow_version_id IS '命中的规则版本';
COMMENT ON COLUMN route_record.rule_id IS '命中的规则标识';
COMMENT ON COLUMN route_record.targets IS '分配目标 JSON';
COMMENT ON COLUMN route_record.reason IS '命中原因 JSON';
COMMENT ON COLUMN route_record.created_at IS '创建时间';

-- ===== 通知与审计 =====
COMMENT ON TABLE outbox_event IS '事件发件箱（本地消息表，保证事件可靠投递）';
COMMENT ON COLUMN outbox_event.id IS '主键';
COMMENT ON COLUMN outbox_event.tenant_id IS '所属租户';
COMMENT ON COLUMN outbox_event.aggregate_id IS '事件聚合根 ID';
COMMENT ON COLUMN outbox_event.event_type IS '事件类型';
COMMENT ON COLUMN outbox_event.payload IS '事件载荷 JSON';
COMMENT ON COLUMN outbox_event.status IS '状态：PENDING 待投递 / PUBLISHED 已投递 / FAILED 失败';
COMMENT ON COLUMN outbox_event.retry_count IS '已重试次数';
COMMENT ON COLUMN outbox_event.next_retry_at IS '下次重试时间';
COMMENT ON COLUMN outbox_event.created_at IS '创建时间';
COMMENT ON COLUMN outbox_event.published_at IS '投递完成时间';
COMMENT ON COLUMN outbox_event.sequence_id IS '全局自增序列（投递排序用）';

COMMENT ON TABLE notification_log IS '通知发送日志';
COMMENT ON COLUMN notification_log.id IS '主键（自增）';
COMMENT ON COLUMN notification_log.tenant_id IS '所属租户';
COMMENT ON COLUMN notification_log.event_id IS '关联的发件箱事件';
COMMENT ON COLUMN notification_log.channel IS '通知渠道';
COMMENT ON COLUMN notification_log.receiver_id IS '接收人';
COMMENT ON COLUMN notification_log.status IS '发送状态';
COMMENT ON COLUMN notification_log.error_message IS '失败原因';
COMMENT ON COLUMN notification_log.retry_count IS '已重试次数';
COMMENT ON COLUMN notification_log.created_at IS '创建时间';

COMMENT ON TABLE audit_log IS '后台操作审计日志';
COMMENT ON COLUMN audit_log.id IS '主键（自增）';
COMMENT ON COLUMN audit_log.tenant_id IS '所属租户';
COMMENT ON COLUMN audit_log.operator_id IS '操作人';
COMMENT ON COLUMN audit_log.action IS '操作类型，如 USER_CREATE / USER_RESET_PASSWORD';
COMMENT ON COLUMN audit_log.target_type IS '目标对象类型，如 USER / STORE';
COMMENT ON COLUMN audit_log.target_id IS '目标对象 ID';
COMMENT ON COLUMN audit_log.before_data IS '变更前数据 JSON';
COMMENT ON COLUMN audit_log.after_data IS '变更后数据 JSON';
COMMENT ON COLUMN audit_log.ip IS '操作来源 IP';
COMMENT ON COLUMN audit_log.device IS '操作设备信息';
COMMENT ON COLUMN audit_log.created_at IS '操作时间';
