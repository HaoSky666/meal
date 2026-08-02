const app = document.querySelector('#app');
const header = document.querySelector('#app-header');
const dishDialog = document.querySelector('#dish-dialog');
const dishForm = document.querySelector('#dish-form');
const stepEditor = document.querySelector('#recipe-steps');
const entityDialog = document.querySelector('#entity-dialog');
const entityForm = document.querySelector('#entity-form');
const entityFields = document.querySelector('#entity-fields');
const toastElement = document.querySelector('#toast');

const state = {
  session: parseStored('meal-session'),
  data: { stores: [], dishes: [], workers: [], workflows: [], orders: [], categories: [] },
  pageData: {},
  page: localStorage.getItem('meal-page') || 'dashboard',
  cart: new Map(),
  selectedWorkOrderId: null,
  eventSource: null,
  entityAction: null,
  loading: false
};

const statusLabels = {
  PENDING_ACCEPTANCE: '等待接单', PENDING: '待抢单', PROCESSING: '处理中', COMPLETED: '已完成',
  CANCELED: '已取消', EXCEPTION: '处理异常', ROUTING_FAILED: '路由失败', OPEN: '营业', CLOSED: '停业',
  ACTIVE: '启用', DISABLED: '停用', ON_SALE: '在售', OFF_SALE: '下架', SOLD_OUT: '售罄',
  PUBLISHED: '已发布', RETRY: '重试中', DEAD: '死信', SENT: '已发送'
};

const adminNav = [
  ['dashboard', '工作台'], ['orders', '订单中心'], ['catalog', '菜单管理'], ['stores', '店铺管理'],
  ['workflows', '流程配置'], ['organization', '组织权限'], ['operations', '系统运维']
];

function parseStored(key) {
  try { return JSON.parse(localStorage.getItem(key)); } catch { return null; }
}

const money = (cents) => `¥${(Number(cents || 0) / 100).toFixed(2)}`;
const time = (value) => value ? new Intl.DateTimeFormat('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' }).format(new Date(value)) : '-';
const escapeHtml = (value = '') => String(value).replace(/[&<>'"]/g, (character) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', "'": '&#39;', '"': '&quot;' })[character]);
const selected = (a, b) => String(a) === String(b) ? 'selected' : '';

function toast(message, isError = false) {
  toastElement.textContent = message;
  toastElement.className = `toast show${isError ? ' error' : ''}`;
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => { toastElement.className = 'toast'; }, 2800);
}

async function refreshSession() {
  if (!state.session?.refreshToken) return false;
  const response = await fetch('/api/auth/refresh', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ refreshToken: state.session.refreshToken }) });
  if (!response.ok) return false;
  state.session = await response.json();
  localStorage.setItem('meal-session', JSON.stringify(state.session));
  return true;
}

async function api(path, options = {}, retry = true) {
  const headers = { 'Content-Type': 'application/json', ...options.headers };
  if (state.session?.accessToken) headers.Authorization = `Bearer ${state.session.accessToken}`;
  const storeId = state.data.stores?.[0]?.id || state.session?.user?.storeIds?.[0];
  if (storeId) headers['x-store-id'] = storeId;
  const response = await fetch(path, { ...options, headers });
  if (response.status === 401 && retry && await refreshSession()) return api(path, options, false);
  if (response.status === 204) return null;
  const data = await response.json();
  if (!response.ok) throw Object.assign(new Error(data.message || '操作失败'), { code: data.code, data });
  return data;
}

async function login(account, password) {
  const response = await fetch('/api/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ account, password, device: navigator.userAgent }) });
  const data = await response.json();
  if (!response.ok) throw new Error(data.message || '登录失败');
  state.session = data;
  localStorage.setItem('meal-session', JSON.stringify(data));
  state.page = data.user.userType === 'ADMIN' ? 'dashboard' : data.user.userType === 'MERCHANT' ? 'work-orders' : 'menu';
  await initializeWorkspace();
}

async function logout() {
  try { await api('/api/auth/logout', { method: 'POST' }); } catch {}
  state.eventSource?.close();
  state.session = null;
  localStorage.removeItem('meal-session');
  header.hidden = true;
  renderLogin();
}

function renderLogin() {
  header.hidden = true;
  app.innerHTML = `<div class="login-shell"><section class="login-panel"><div class="brand large-brand"><span class="brand-mark">HS</span><span><strong>昊食点餐</strong><small>多门店订单协作系统</small></span></div><div><p class="eyebrow">安全登录</p><h1>进入工作区</h1></div><form id="login-form" class="stack-form"><label>账号<input name="account" required autocomplete="username" placeholder="请输入账号"></label><label>密码<input name="password" type="password" required autocomplete="current-password" placeholder="请输入密码"></label><button class="primary-button" type="submit">登录</button></form><div class="demo-accounts"><button data-login="admin|admin123">管理员</button><button data-login="xiaolin|demo123">商家小林</button><button data-login="customer|demo123">顾客</button></div></section><aside class="login-aside"><strong>订单从下单到完成，每一步都有记录。</strong><span>多租户 · 原子抢单 · 可靠通知 · 全程审计</span></aside></div>`;
}

async function loadCommon() {
  state.data = await api('/api/bootstrap');
  document.querySelector('#current-user').textContent = `${state.session.user.name} · ${state.session.user.roleName}`;
  document.querySelector('#current-store').textContent = state.data.stores[0]?.name || '未选择店铺';
}

async function loadPageData() {
  const type = state.session.user.userType;
  if (type === 'ADMIN') {
    const loaders = {
      dashboard: [['dashboard', '/api/admin/dashboard']],
      stores: [['stores', '/api/admin/stores']],
      catalog: [['categories', '/api/admin/categories']],
      workflows: [['groups', '/api/admin/handling-groups']],
      organization: [['groups', '/api/admin/handling-groups'], ['users', '/api/admin/users'], ['roles', '/api/admin/roles']],
      operations: [['audit', '/api/admin/audit-logs'], ['outbox', '/api/admin/outbox'], ['notifications', '/api/admin/notification-logs']]
    };
    await Promise.all((loaders[state.page] || []).map(async ([key, path]) => { state.pageData[key] = await api(path); }));
  }
  if (type === 'MERCHANT') state.pageData.workOrders = await api('/api/b/work-orders');
}

async function initializeWorkspace() {
  header.hidden = false;
  state.loading = true;
  app.innerHTML = '<div class="page-shell"><div class="empty-list">正在加载工作区...</div></div>';
  await loadCommon();
  await loadPageData();
  state.loading = false;
  connectEvents();
  render();
}

function connectEvents() {
  state.eventSource?.close();
  state.eventSource = new EventSource(`/api/events?access_token=${encodeURIComponent(state.session.accessToken)}`);
  state.eventSource.onopen = () => document.querySelector('.live-status')?.classList.remove('offline');
  state.eventSource.onerror = () => document.querySelector('.live-status')?.classList.add('offline');
  ['catalog-changed', 'workflow-changed', 'work-order-created', 'work-order-accepted', 'work-order-completed', 'work-order-exception', 'order-changed'].forEach((eventName) => {
    state.eventSource.addEventListener(eventName, () => {
      clearTimeout(connectEvents.timer);
      connectEvents.timer = setTimeout(() => refreshCurrent().catch(() => {}), 180);
    });
  });
}

async function refreshCurrent() {
  await loadCommon();
  await loadPageData();
  render();
}

function statusPill(status) {
  return `<span class="status-pill status-${escapeHtml(status)}">${statusLabels[status] || escapeHtml(status)}</span>`;
}

function pageHeading(eyebrow, title, subtitle, action = '') {
  return `<div class="page-heading"><div><p class="eyebrow">${eyebrow}</p><h1>${title}</h1><p>${subtitle}</p></div>${action}</div>`;
}

function renderAdminShell(content) {
  return `<div class="admin-app"><aside class="side-nav"><div class="side-caption">管理后台</div>${adminNav.map(([id, label]) => `<button class="${state.page === id ? 'active' : ''}" data-page="${id}">${label}</button>`).join('')}</aside><section class="workspace">${content}</section></div>`;
}

function renderDashboard() {
  const data = state.pageData.dashboard || { orders: {}, workOrders: {}, outbox: {} };
  const pending = data.orders.PENDING_ACCEPTANCE || 0;
  return `${pageHeading('经营概览', '工作台', '今日订单、工单与系统投递状态。')}<div class="metric-row"><div class="metric"><span>等待接单</span><strong>${pending}<small>单</small></strong></div><div class="metric"><span>处理中</span><strong>${data.orders.PROCESSING || 0}<small>单</small></strong></div><div class="metric"><span>待处理工单</span><strong>${data.workOrders.PENDING || 0}<small>张</small></strong></div><div class="metric"><span>最长等待</span><strong>${data.pendingWaitSeconds || 0}<small>秒</small></strong></div></div><div class="dashboard-grid"><section><div class="section-header"><div><h2>最近订单</h2><p>聚合状态实时刷新</p></div></div>${ordersTable(state.data.orders.slice(0, 10), false)}</section><section><div class="section-header"><div><h2>运行状态</h2><p>会话、消息与审计</p></div></div><div class="ops-summary"><div><span>活跃会话</span><strong>${data.activeSessions || 0}</strong></div><div><span>待发布事件</span><strong>${data.outbox.PENDING || 0}</strong></div><div><span>死信事件</span><strong>${data.outbox.DEAD || 0}</strong></div><div><span>审计记录</span><strong>${data.auditCount || 0}</strong></div></div></section></div>`;
}

function ordersTable(orders, actions = true) {
  if (!orders.length) return '<div class="empty-list">暂无订单</div>';
  return `<div class="table-wrap"><table><thead><tr><th>订单号</th><th>顾客</th><th>明细</th><th>金额</th><th>状态</th><th>时间</th>${actions ? '<th>操作</th>' : ''}</tr></thead><tbody>${orders.map((order) => `<tr><td><strong>${escapeHtml(order.order_no)}</strong></td><td>${escapeHtml(order.customer_name)}</td><td>${order.items.map((item) => `${escapeHtml(item.dish_name)} × ${item.quantity}`).join('、')}</td><td>${money(order.total_amount)}</td><td>${statusPill(order.status)}</td><td>${time(order.created_at)}</td>${actions ? `<td class="table-actions">${!['COMPLETED', 'CANCELED'].includes(order.status) ? `<button class="text-button danger-text" data-action="admin-cancel" data-id="${order.id}">取消</button>` : ''}${['EXCEPTION', 'ROUTING_FAILED', 'PENDING_ACCEPTANCE'].includes(order.status) ? `<button class="text-button" data-action="reroute" data-id="${order.id}">重路由</button>` : ''}</td>` : ''}</tr>`).join('')}</tbody></table></div>`;
}

function renderOrders() {
  const filters = ['ALL', 'PENDING_ACCEPTANCE', 'PROCESSING', 'COMPLETED', 'EXCEPTION', 'CANCELED'];
  return `${pageHeading('订单中心', '全部订单', '查看聚合状态、处理历史并处置异常。')}<div class="filter-row">${filters.map((filter) => `<button class="filter-button ${state.pageData.orderFilter === filter || !state.pageData.orderFilter && filter === 'ALL' ? 'active' : ''}" data-order-filter="${filter}">${filter === 'ALL' ? '全部' : statusLabels[filter]}</button>`).join('')}</div>${ordersTable(state.data.orders.filter((order) => !state.pageData.orderFilter || state.pageData.orderFilter === 'ALL' || order.status === state.pageData.orderFilter))}`;
}

function renderCatalog() {
  return `${pageHeading('门店经营', '菜单管理', '维护分类、菜品、门店售价与制作步骤版本。', '<button class="primary-button" data-action="new-dish">新增菜品</button>')}<div class="split-band"><section><div class="section-header"><div><h2>菜品</h2><p>当前门店可售配置</p></div></div><div class="table-wrap"><table><thead><tr><th>菜品</th><th>分类</th><th>售价</th><th>步骤版本</th><th>状态</th><th>操作</th></tr></thead><tbody>${state.data.dishes.map((dish) => `<tr><td><div class="dish-cell"><img class="dish-thumb" src="${escapeHtml(dish.image)}" alt="${escapeHtml(dish.name)}"><span><strong>${escapeHtml(dish.name)}</strong><small>${escapeHtml(dish.description)}</small></span></div></td><td>${escapeHtml(dish.category)}</td><td>${money(dish.price)}</td><td>v${dish.recipeVersion} · ${dish.steps.length} 步</td><td>${statusPill(dish.status)}</td><td><button class="text-button" data-action="edit-dish" data-id="${dish.id}">编辑</button><button class="text-button" data-action="toggle-sale" data-id="${dish.id}" data-status="${dish.status === 'ON_SALE' ? 'SOLD_OUT' : 'ON_SALE'}">${dish.status === 'ON_SALE' ? '售罄' : '恢复'}</button></td></tr>`).join('')}</tbody></table></div></section><section class="compact-section"><div class="section-header"><div><h2>菜品分类</h2><p>排序和启停</p></div><button class="secondary-button" data-action="new-category">新增</button></div>${(state.pageData.categories || state.data.categories).map((category) => `<div class="list-row"><span><strong>${escapeHtml(category.name)}</strong><small>排序 ${category.sort_no}</small></span>${statusPill(category.status)}</div>`).join('')}</section></div>`;
}

function renderStores() {
  const stores = state.pageData.stores || [];
  return `${pageHeading('门店经营', '店铺管理', '维护营业状态、营业时间、联系方式和取餐说明。', '<button class="primary-button" data-action="new-store">新增店铺</button>')}<div class="entity-grid">${stores.map((store) => `<article class="entity-card"><div><p class="eyebrow">${escapeHtml(store.id)}</p><h2>${escapeHtml(store.name)}</h2></div>${statusPill(store.status)}<dl><dt>营业时间</dt><dd>${escapeHtml(store.businessHours?.start || '-')} - ${escapeHtml(store.businessHours?.end || '-')}</dd><dt>联系电话</dt><dd>${escapeHtml(store.contact || '-')}</dd><dt>取餐说明</dt><dd>${escapeHtml(store.pickup_note || '-')}</dd></dl><button class="secondary-button" data-action="toggle-store" data-id="${store.id}" data-status="${store.status === 'OPEN' ? 'CLOSED' : 'OPEN'}">${store.status === 'OPEN' ? '暂停营业' : '恢复营业'}</button></article>`).join('')}</div>`;
}

function renderWorkflows() {
  const groups = state.pageData.groups || [];
  return `${pageHeading('流程配置', '路由规则', '按优先级匹配分类，发布后形成不可变版本。', '<button class="primary-button" data-action="new-workflow">新增规则</button>')}<div class="workflow-list">${state.data.workflows.map((workflow) => `<section class="workflow-row"><div><p class="eyebrow">优先级 ${workflow.priority}</p><h2>${escapeHtml(workflow.name)}</h2><p>${workflow.isDefault ? '默认兜底规则' : `分类 ${escapeHtml(workflow.category_id)}`} · ${escapeHtml(groups.find((group) => group.id === workflow.group_id)?.name || workflow.group_id)}</p></div><div class="workflow-targets">${workflow.candidateIds.map((id) => `<span>${escapeHtml(state.data.workers.find((worker) => worker.id === id)?.name || id)}</span>`).join('')}</div><div><b>v${workflow.version_no}</b>${statusPill(workflow.active ? 'ACTIVE' : 'DISABLED')}</div><button class="secondary-button" data-action="publish-workflow" data-id="${workflow.id}">发布新版本</button></section>`).join('')}</div>`;
}

function renderOrganization() {
  const groups = state.pageData.groups || [];
  const users = state.pageData.users || [];
  const roles = state.pageData.roles || [];
  return `${pageHeading('组织权限', '用户与处理组', '角色权限叠加门店及处理组数据范围。', '<button class="primary-button" data-action="new-user">新增用户</button>')}<div class="dashboard-grid"><section><div class="section-header"><div><h2>用户</h2><p>${users.length} 个账号</p></div></div><div class="table-wrap"><table><thead><tr><th>姓名</th><th>账号</th><th>角色</th><th>门店范围</th><th>状态</th></tr></thead><tbody>${users.map((user) => `<tr><td><strong>${escapeHtml(user.name)}</strong></td><td>${escapeHtml(user.account)}</td><td>${escapeHtml(user.roleName)}</td><td>${user.storeIds.length} 家</td><td>${statusPill(user.status)}</td></tr>`).join('')}</tbody></table></div></section><section><div class="section-header"><div><h2>处理组</h2><p>终端类型和成员范围</p></div><button class="secondary-button" data-action="new-group">新增</button></div>${groups.map((group) => `<div class="list-row"><span><strong>${escapeHtml(group.name)}</strong><small>${group.terminalTypes.join(' / ')}</small></span><b>${state.data.workers.filter((worker) => worker.group_id === group.id).length} 人</b></div>`).join('')}<div class="section-header role-header"><div><h2>角色</h2><p>权限集合</p></div></div>${roles.map((role) => `<div class="list-row"><span><strong>${escapeHtml(role.name)}</strong><small>${role.permissions.join('、')}</small></span><b>${role.data_scope}</b></div>`).join('')}</section></div>`;
}

function renderOperations() {
  const outbox = state.pageData.outbox || [];
  const notifications = state.pageData.notifications || [];
  const audit = state.pageData.audit || [];
  return `${pageHeading('系统运维', '可靠投递与审计', '查看 Outbox、通知结果和敏感操作记录。')}<div class="ops-columns"><section><div class="section-header"><div><h2>Outbox 事件</h2><p>最近 ${outbox.length} 条</p></div></div>${simpleRows(outbox.slice(0, 30).map((item) => [item.event_type, `#${item.id} · 重试 ${item.retry_count}`, statusPill(item.status), ['DEAD', 'RETRY'].includes(item.status) ? `<button class="text-button" data-action="retry-outbox" data-id="${item.id}">重试</button>` : '']))}</section><section><div class="section-header"><div><h2>通知记录</h2><p>通道投递结果</p></div></div>${simpleRows(notifications.slice(0, 30).map((item) => [item.channel, `事件 #${item.event_id} · ${escapeHtml(item.receiver_id || '-')}`, statusPill(item.status), '']))}</section><section><div class="section-header"><div><h2>审计日志</h2><p>操作者与前后状态</p></div></div>${simpleRows(audit.slice(0, 30).map((item) => [item.action, `${escapeHtml(item.operator_id || '系统')} · ${time(item.created_at)}`, `<span>${escapeHtml(item.target_type)}</span>`, '']))}</section></div>`;
}

function simpleRows(rows) {
  return rows.length ? `<div class="simple-list">${rows.map((row) => `<div><span><strong>${row[0]}</strong><small>${row[1]}</small></span>${row[2]}${row[3]}</div>`).join('')}</div>` : '<div class="empty-list">暂无记录</div>';
}

function renderCustomer() {
  const total = [...state.cart].reduce((sum, [id, quantity]) => sum + (state.data.dishes.find((dish) => dish.id === id)?.price || 0) * quantity, 0);
  const orders = state.data.orders.filter((order) => order.customer_id === state.session.user.id);
  return `<div class="page-shell customer-shell">${pageHeading('顾客端', state.data.stores[0]?.name || '门店菜单', '选择堂食或到店自取，订单免支付直接进入待接单。')}<div class="customer-layout"><section><div class="category-tabs"><button class="active">全部</button>${state.data.categories.map((item) => `<button>${escapeHtml(item.name)}</button>`).join('')}</div><div class="menu-grid">${state.data.dishes.filter((dish) => dish.status === 'ON_SALE').map((dish) => { const quantity = state.cart.get(dish.id) || 0; return `<article class="dish-card"><img src="${escapeHtml(dish.image)}" alt="${escapeHtml(dish.name)}"><div class="dish-card-body"><p class="eyebrow">${escapeHtml(dish.category)}</p><h3>${escapeHtml(dish.name)}</h3><p>${escapeHtml(dish.description)}</p><div class="dish-card-footer"><span class="price">${money(dish.price)}</span><div class="stepper"><button data-action="cart-minus" data-id="${dish.id}" aria-label="减少">−</button><span>${quantity}</span><button data-action="cart-plus" data-id="${dish.id}" aria-label="增加">+</button></div></div></div></article>`; }).join('')}</div><section class="customer-orders"><div class="section-header"><div><h2>我的订单</h2><p>状态时间线</p></div></div>${orders.map((order) => `<article class="customer-order"><div><strong>${escapeHtml(order.order_no)}</strong><small> · ${time(order.created_at)}</small></div>${statusPill(order.status)}<p>${order.items.map((item) => `${escapeHtml(item.dish_name)} × ${item.quantity}`).join('、')} · ${money(order.total_amount)}</p><div class="order-timeline">${order.timeline.map((item) => `<span class="${item.toStatus === order.status ? 'active' : ''}"><b></b>${statusLabels[item.toStatus]}<small>${time(item.createdAt)}</small></span>`).join('')}</div>${order.status === 'PENDING_ACCEPTANCE' ? `<button class="text-button cancel-order" data-action="customer-cancel" data-id="${order.id}">取消订单</button>` : ''}</article>`).join('') || '<div class="empty-list">还没有订单</div>'}</section></section><aside class="cart-panel"><h2>本次点单</h2>${state.cart.size ? `<div class="cart-items">${[...state.cart].map(([id, quantity]) => { const dish = state.data.dishes.find((item) => item.id === id); return `<div class="cart-item"><span>${escapeHtml(dish.name)} × ${quantity}</span><strong>${money(dish.price * quantity)}</strong></div>`; }).join('')}</div>` : '<div class="cart-empty">还没有选择菜品</div>'}<form id="order-form" class="stack-form"><label>订单类型<select name="orderType"><option value="PICKUP">到店自取</option><option value="DINE_IN">堂食</option></select></label><textarea name="note" rows="2" placeholder="口味、忌口或取餐备注"></textarea><div class="cart-total"><span>合计</span><strong>${money(total)}</strong></div><button class="primary-button" type="submit" ${state.cart.size ? '' : 'disabled'}>提交订单</button></form></aside></div></div>`;
}

function renderRecipe(item) {
  return `<section class="recipe-dish"><h3>${escapeHtml(item.dish_name)} <small>× ${item.quantity}</small></h3><div class="recipe-timeline">${item.recipe.map((step, index) => `<div class="recipe-step"><span class="step-number">${index + 1}</span><div><strong>${escapeHtml(step.title)}</strong><p>${escapeHtml(step.instruction)}</p></div><span class="duration">${step.durationMin ? `约 ${step.durationMin} 分钟` : ''}</span></div>`).join('')}</div></section>`;
}

function renderMerchant() {
  const works = state.pageData.workOrders || [];
  if (!works.some((item) => item.id === state.selectedWorkOrderId)) state.selectedWorkOrderId = works[0]?.id || null;
  const selectedWork = works.find((item) => item.id === state.selectedWorkOrderId);
  const canManage = state.session.user.permissions.includes('DISH_MANAGE');
  const catalog = state.page === 'merchant-catalog' && canManage;
  return `<div class="page-shell">${pageHeading('商家端', catalog ? '菜品维护' : '工单处理', catalog ? '发布菜品和制作步骤版本。' : '当前店铺与处理组授权范围内的工单。', catalog ? '<button class="primary-button" data-action="new-dish">新增菜品</button>' : '')}<nav class="merchant-subnav"><button class="${catalog ? '' : 'active'}" data-page="work-orders">工单处理</button>${canManage ? `<button class="${catalog ? 'active' : ''}" data-page="merchant-catalog">菜品维护</button>` : ''}</nav>${catalog ? renderMerchantCatalog() : `<div class="merchant-layout"><section><div class="section-header"><div><h2>我的工单</h2><p>待抢与处理中</p></div></div><div class="work-list">${works.map((work) => `<button class="work-card ${work.id === state.selectedWorkOrderId ? 'active' : ''}" data-action="select-work" data-id="${work.id}"><div class="work-card-top"><strong>${escapeHtml(work.order_no)}</strong>${statusPill(work.status)}</div><p>${work.items.map((item) => `${escapeHtml(item.dish_name)} × ${item.quantity}`).join('、')}</p><small>${time(work.order_created_at)}</small></button>`).join('') || '<div class="empty-list">当前没有工单</div>'}</div></section><section class="work-detail">${selectedWork ? `<div class="work-detail-header"><div><p class="eyebrow">制作工单</p><h2>${escapeHtml(selectedWork.order_no)}</h2><p>${selectedWork.assignee_name ? `处理人 ${escapeHtml(selectedWork.assignee_name)}` : `候选 ${selectedWork.candidates.map((item) => escapeHtml(item.name)).join('、')}`}</p></div>${statusPill(selectedWork.status)}</div><div class="work-detail-body"><div class="order-meta"><div><span>顾客</span><strong>${escapeHtml(selectedWork.customer_name)}</strong></div><div><span>下单时间</span><strong>${time(selectedWork.order_created_at)}</strong></div><div><span>备注</span><strong>${escapeHtml(selectedWork.note || '无')}</strong></div></div>${selectedWork.items.map(renderRecipe).join('')}</div><div class="work-actions">${selectedWork.status === 'PENDING' ? `<button class="primary-button" data-action="accept-work" data-id="${selectedWork.id}">接单</button>` : selectedWork.status === 'PROCESSING' ? `<button class="danger-button" data-action="report-exception" data-id="${selectedWork.id}">上报异常</button><button class="primary-button" data-action="complete-work" data-id="${selectedWork.id}">处理完成</button>` : ''}</div>` : '<div class="work-detail-empty">选择工单查看详情</div>'}</section></div>`}</div>`;
}

function renderMerchantCatalog() {
  return `<div class="merchant-dish-grid">${state.data.dishes.map((dish) => `<article class="merchant-dish-card"><img src="${escapeHtml(dish.image)}" alt="${escapeHtml(dish.name)}"><div class="merchant-dish-body"><div class="merchant-dish-title"><div><p class="eyebrow">${escapeHtml(dish.category)}</p><h3>${escapeHtml(dish.name)}</h3></div><strong>${money(dish.price)}</strong></div><p>${escapeHtml(dish.description)}</p><div class="step-summary">${dish.steps.map((step, index) => `<span><b>${index + 1}</b>${escapeHtml(step.title)}</span>`).join('')}</div><button class="secondary-button" data-action="edit-dish" data-id="${dish.id}">编辑并发布</button></div></article>`).join('')}</div>`;
}

function render() {
  if (!state.session) return renderLogin();
  const type = state.session.user.userType;
  if (type === 'CUSTOMER') return void (app.innerHTML = renderCustomer());
  if (type === 'MERCHANT') return void (app.innerHTML = renderMerchant());
  const pages = { dashboard: renderDashboard, orders: renderOrders, catalog: renderCatalog, stores: renderStores, workflows: renderWorkflows, organization: renderOrganization, operations: renderOperations };
  app.innerHTML = renderAdminShell((pages[state.page] || renderDashboard)());
}

function addRecipeRow(step = {}) {
  const row = document.createElement('div');
  row.className = 'recipe-row';
  row.innerHTML = `<span>${stepEditor.children.length + 1}</span><input name="stepTitle" required value="${escapeHtml(step.title || '')}" placeholder="步骤名称"><input class="instruction-input" name="stepInstruction" required value="${escapeHtml(step.instruction || '')}" placeholder="操作说明"><input name="stepDuration" type="number" min="0" value="${Number(step.durationMin || 0)}" aria-label="参考分钟"><button type="button" class="icon-button" data-remove-step aria-label="删除步骤">×</button>`;
  stepEditor.append(row);
}

function openDishDialog(dish) {
  dishForm.reset();
  stepEditor.innerHTML = '';
  document.querySelector('#dish-dialog-title').textContent = dish ? '编辑并发布菜品' : '新增并发布菜品';
  dishForm.elements.id.value = dish?.id || '';
  dishForm.elements.name.value = dish?.name || '';
  dishForm.elements.category.value = dish?.category || '';
  dishForm.elements.price.value = dish ? (dish.price / 100).toFixed(2) : '';
  dishForm.elements.image.value = dish?.image || '';
  dishForm.elements.description.value = dish?.description || '';
  (dish?.steps?.length ? dish.steps : [{}]).forEach(addRecipeRow);
  dishDialog.showModal();
}

function field(label, name, value = '', type = 'text', extra = '') {
  return `<label>${label}<input name="${name}" type="${type}" value="${escapeHtml(value)}" ${extra}></label>`;
}

function openEntity(title, action, fields) {
  state.entityAction = action;
  document.querySelector('#entity-dialog-title').textContent = title;
  entityFields.innerHTML = fields;
  entityDialog.showModal();
}

function openNewUser() {
  const roles = state.pageData.roles || [];
  const groups = state.pageData.groups || [];
  openEntity('新增用户', 'create-user', `${field('账号', 'account', '', 'text', 'required')}${field('姓名', 'name', '', 'text', 'required')}${field('手机号', 'mobile')}${field('初始密码', 'password', '', 'password', 'required')}<label>角色<select name="roleId">${roles.map((role) => `<option value="${role.id}">${escapeHtml(role.name)}</option>`).join('')}</select></label><label>用户类型<select name="userType"><option value="MERCHANT">商家用户</option><option value="ADMIN">后台用户</option></select></label><label>处理组<select name="groupId"><option value="">无</option>${groups.map((group) => `<option value="${group.id}">${escapeHtml(group.name)}</option>`).join('')}</select></label><input type="hidden" name="storeIds" value="${state.data.stores[0]?.id || ''}">`);
}

app.addEventListener('click', async (event) => {
  const loginButton = event.target.closest('[data-login]');
  if (loginButton) {
    const [account, password] = loginButton.dataset.login.split('|');
    try { await login(account, password); } catch (error) { toast(error.message, true); }
    return;
  }
  const pageButton = event.target.closest('[data-page]');
  if (pageButton) {
    state.page = pageButton.dataset.page;
    localStorage.setItem('meal-page', state.page);
    await loadPageData(); render(); return;
  }
  const filterButton = event.target.closest('[data-order-filter]');
  if (filterButton) { state.pageData.orderFilter = filterButton.dataset.orderFilter; render(); return; }
  const button = event.target.closest('[data-action]');
  if (!button) return;
  const action = button.dataset.action;
  const id = Number(button.dataset.id) || button.dataset.id;
  try {
    if (action === 'new-dish') openDishDialog();
    if (action === 'edit-dish') openDishDialog(state.data.dishes.find((dish) => dish.id === id));
    if (action === 'cart-plus') state.cart.set(id, (state.cart.get(id) || 0) + 1);
    if (action === 'cart-minus') { const value = (state.cart.get(id) || 0) - 1; value > 0 ? state.cart.set(id, value) : state.cart.delete(id); }
    if (action === 'select-work') state.selectedWorkOrderId = id;
    if (action === 'accept-work') { const work = state.pageData.workOrders.find((item) => item.id === id); await api(`/api/b/work-orders/${id}/accept`, { method: 'POST', body: JSON.stringify({ version: work.version }) }); toast('接单成功'); await refreshCurrent(); }
    if (action === 'complete-work') { await api(`/api/b/work-orders/${id}/complete`, { method: 'POST', body: '{}' }); toast('工单已完成'); await refreshCurrent(); }
    if (action === 'report-exception') { const reason = prompt('请输入异常原因'); if (reason) { await api(`/api/b/work-orders/${id}/report-exception`, { method: 'POST', body: JSON.stringify({ reason }) }); toast('异常已上报'); await refreshCurrent(); } }
    if (action === 'customer-cancel') { const reason = prompt('请输入取消原因'); if (reason !== null) { await api(`/api/c/orders/${id}/cancel`, { method: 'POST', body: JSON.stringify({ reason }) }); toast('订单已取消'); await refreshCurrent(); } }
    if (action === 'admin-cancel') { const reason = prompt('请输入商家取消原因'); if (reason) { await api(`/api/admin/orders/${id}/cancel`, { method: 'POST', body: JSON.stringify({ reason }) }); toast('订单已取消'); await refreshCurrent(); } }
    if (action === 'reroute') { const groups = state.pageData.groups || await api('/api/admin/handling-groups'); state.pageData.groups = groups; openEntity('人工重新路由', `reroute:${id}`, `<label class="span-2">处理组<select name="groupId">${groups.map((group) => `<option value="${group.id}">${escapeHtml(group.name)}</option>`).join('')}</select></label><label class="span-2">候选处理人<select name="candidateIds" multiple size="4">${state.data.workers.map((worker) => `<option value="${worker.id}">${escapeHtml(worker.name)} · ${escapeHtml(worker.group_name)}</option>`).join('')}</select></label>${field('处置原因', 'reason', '', 'text', 'required')}`); }
    if (action === 'toggle-sale') { await api(`/api/b/dishes/${id}/sale-status`, { method: 'POST', body: JSON.stringify({ status: button.dataset.status }) }); await refreshCurrent(); }
    if (action === 'toggle-store') { const store = state.pageData.stores.find((item) => item.id === id); await api(`/api/admin/stores/${id}`, { method: 'PUT', body: JSON.stringify({ name: store.name, status: button.dataset.status, businessHours: store.businessHours, contact: store.contact, pickupNote: store.pickup_note }) }); await refreshCurrent(); }
    if (action === 'new-store') openEntity('新增店铺', 'create-store', `${field('店铺名称', 'name', '', 'text', 'required')}${field('联系电话', 'contact')}${field('营业开始', 'start', '06:00', 'time')}${field('营业结束', 'end', '23:00', 'time')}<label class="span-2">取餐说明<textarea name="pickupNote" rows="2"></textarea></label>`);
    if (action === 'new-category') openEntity('新增分类', 'create-category', `${field('分类名称', 'name', '', 'text', 'required')}${field('排序', 'sortNo', '0', 'number')}`);
    if (action === 'new-group') openEntity('新增处理组', 'create-group', `${field('处理组名称', 'name', '', 'text', 'required')}<label>终端类型<select name="terminalTypes" multiple><option value="ANDROID_B" selected>Android B</option><option value="PC" selected>PC 工作台</option></select></label>`);
    if (action === 'new-user') openNewUser();
    if (action === 'new-workflow') { const groups = state.pageData.groups || []; openEntity('新增路由规则', 'create-workflow', `${field('规则名称', 'name', '', 'text', 'required')}<label>菜品分类<select name="categoryId"><option value="">默认规则</option>${state.data.categories.map((item) => `<option value="${item.id}">${escapeHtml(item.name)}</option>`).join('')}</select></label>${field('优先级', 'priority', '100', 'number')}<label>处理组<select name="groupId">${groups.map((group) => `<option value="${group.id}">${escapeHtml(group.name)}</option>`).join('')}</select></label><label class="span-2">候选人<select name="candidateIds" multiple size="4">${state.data.workers.map((worker) => `<option value="${worker.id}">${escapeHtml(worker.name)} · ${escapeHtml(worker.group_name)}</option>`).join('')}</select></label>`); }
    if (action === 'publish-workflow') { const workflow = state.data.workflows.find((item) => item.id === id); await api(`/api/admin/workflows/${id}`, { method: 'PUT', body: JSON.stringify({ name: workflow.name, candidateIds: workflow.candidateIds }) }); toast('新版本已发布'); await refreshCurrent(); }
    if (action === 'retry-outbox') { await api(`/api/admin/outbox/${id}/retry`, { method: 'POST', body: '{}' }); toast('已加入重试队列'); await refreshCurrent(); }
    render();
  } catch (error) { toast(error.message, true); }
});

app.addEventListener('submit', async (event) => {
  event.preventDefault();
  try {
    if (event.target.id === 'login-form') { const form = new FormData(event.target); await login(form.get('account'), form.get('password')); return; }
    if (event.target.id === 'order-form') { const form = new FormData(event.target); await api('/api/c/orders', { method: 'POST', headers: { 'Idempotency-Key': crypto.randomUUID() }, body: JSON.stringify({ orderType: form.get('orderType'), note: form.get('note'), items: [...state.cart].map(([dishId, quantity]) => ({ dishId, quantity })) }) }); state.cart.clear(); toast('下单成功'); await refreshCurrent(); }
  } catch (error) { toast(error.message, true); }
});

entityForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  const form = new FormData(entityForm);
  try {
    if (state.entityAction === 'create-store') await api('/api/admin/stores', { method: 'POST', body: JSON.stringify({ name: form.get('name'), contact: form.get('contact'), businessHours: { start: form.get('start'), end: form.get('end') }, pickupNote: form.get('pickupNote') }) });
    if (state.entityAction === 'create-category') await api('/api/admin/categories', { method: 'POST', body: JSON.stringify({ name: form.get('name'), sortNo: Number(form.get('sortNo')) }) });
    if (state.entityAction === 'create-group') await api('/api/admin/handling-groups', { method: 'POST', body: JSON.stringify({ name: form.get('name'), terminalTypes: form.getAll('terminalTypes') }) });
    if (state.entityAction === 'create-user') await api('/api/admin/users', { method: 'POST', body: JSON.stringify({ account: form.get('account'), name: form.get('name'), mobile: form.get('mobile'), password: form.get('password'), roleId: form.get('roleId'), userType: form.get('userType'), groupId: form.get('groupId'), storeIds: [form.get('storeIds')] }) });
    if (state.entityAction === 'create-workflow') await api('/api/admin/workflows', { method: 'POST', body: JSON.stringify({ name: form.get('name'), categoryId: form.get('categoryId') || null, isDefault: !form.get('categoryId'), priority: Number(form.get('priority')), groupId: form.get('groupId'), candidateIds: form.getAll('candidateIds') }) });
    if (state.entityAction?.startsWith('reroute:')) await api(`/api/admin/orders/${state.entityAction.split(':')[1]}/reroute`, { method: 'POST', body: JSON.stringify({ groupId: form.get('groupId'), candidateIds: form.getAll('candidateIds'), reason: form.get('reason') }) });
    entityDialog.close(); toast('保存成功'); await refreshCurrent();
  } catch (error) { toast(error.message, true); }
});

dishForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  const form = new FormData(dishForm);
  const titles = form.getAll('stepTitle');
  const instructions = form.getAll('stepInstruction');
  const durations = form.getAll('stepDuration');
  const payload = { name: form.get('name'), category: form.get('category'), price: Math.round(Number(form.get('price')) * 100), image: form.get('image'), description: form.get('description'), status: 'ON_SALE', steps: titles.map((title, index) => ({ title, instruction: instructions[index], durationMin: Number(durations[index]) || 0 })) };
  try { const id = form.get('id'); await api(id ? `/api/admin/dishes/${id}` : '/api/admin/dishes', { method: id ? 'PUT' : 'POST', body: JSON.stringify(payload) }); dishDialog.close(); toast('菜品版本已发布'); await refreshCurrent(); } catch (error) { toast(error.message, true); }
});

document.querySelector('#logout-button').addEventListener('click', logout);
document.querySelector('#add-step').addEventListener('click', () => addRecipeRow());
stepEditor.addEventListener('click', (event) => { const button = event.target.closest('[data-remove-step]'); if (button && stepEditor.children.length > 1) { button.closest('.recipe-row').remove(); [...stepEditor.children].forEach((row, index) => { row.querySelector('span').textContent = index + 1; }); } });
document.querySelectorAll('[data-close-dialog]').forEach((button) => button.addEventListener('click', () => dishDialog.close()));
document.querySelectorAll('[data-close-entity]').forEach((button) => button.addEventListener('click', () => entityDialog.close()));

if (state.session) initializeWorkspace().catch(() => logout()); else renderLogin();
