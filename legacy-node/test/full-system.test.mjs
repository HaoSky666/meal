import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createMealServer } from '../src/server-app.mjs';

async function withServer(run) {
  const app = createMealServer({ dbPath: ':memory:' });
  app.server.listen(0, '127.0.0.1');
  await once(app.server, 'listening');
  const baseUrl = `http://127.0.0.1:${app.server.address().port}`;
  try {
    await run(baseUrl, app);
  } finally {
    app.server.close();
    await once(app.server, 'close');
    app.close();
  }
}

async function request(baseUrl, path, options = {}) {
  const headers = { ...options.headers };
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';
  const response = await fetch(`${baseUrl}${path}`, { ...options, headers });
  const text = await response.text();
  return { response, body: text ? JSON.parse(text) : null };
}

async function login(baseUrl, account, password = 'demo123') {
  const result = await request(baseUrl, '/api/auth/login', {
    method: 'POST',
    body: JSON.stringify({ account, password, device: '自动化测试' })
  });
  assert.equal(result.response.status, 200, result.body?.message);
  return result.body;
}

function auth(session, extra = {}) {
  return { Authorization: `Bearer ${session.accessToken}`, ...extra };
}

const delay = (milliseconds) => new Promise((resolve) => setTimeout(resolve, milliseconds));

test('正式接口强制认证，会话支持轮换注销并执行端侧权限隔离', async () => {
  await withServer(async (baseUrl) => {
    const anonymous = await request(baseUrl, '/api/bootstrap');
    assert.equal(anonymous.response.status, 401);

    const badLogin = await request(baseUrl, '/api/auth/login', {
      method: 'POST', body: JSON.stringify({ account: 'admin', password: '错误密码' })
    });
    assert.equal(badLogin.response.status, 401);

    const customer = await login(baseUrl, 'customer');
    const customerBootstrap = await request(baseUrl, '/api/bootstrap', { headers: auth(customer) });
    assert.equal(customerBootstrap.response.status, 200);
    assert.deepEqual(customerBootstrap.body.workers, []);
    assert.deepEqual(customerBootstrap.body.workflows, []);

    const merchantApi = await request(baseUrl, '/api/b/sync?cursor=0', { headers: auth(customer) });
    const adminApi = await request(baseUrl, '/api/admin/dashboard', { headers: auth(customer) });
    assert.equal(merchantApi.response.status, 403);
    assert.equal(adminApi.response.status, 403);

    const merchant = await login(baseUrl, 'ajie');
    const customerApi = await request(baseUrl, '/api/c/orders', { headers: auth(merchant) });
    const usersApi = await request(baseUrl, '/api/admin/users', { headers: auth(merchant) });
    assert.equal(customerApi.response.status, 403);
    assert.equal(usersApi.response.status, 403);

    const refreshed = await request(baseUrl, '/api/auth/refresh', {
      method: 'POST', body: JSON.stringify({ refreshToken: customer.refreshToken })
    });
    assert.equal(refreshed.response.status, 200);
    assert.notEqual(refreshed.body.accessToken, customer.accessToken);
    assert.equal((await request(baseUrl, '/api/auth/me', { headers: auth(customer) })).response.status, 401);
    assert.equal((await request(baseUrl, '/api/auth/me', { headers: auth(refreshed.body) })).response.status, 200);

    const logout = await request(baseUrl, '/api/auth/logout', { method: 'POST', headers: auth(refreshed.body) });
    assert.equal(logout.response.status, 204);
    assert.equal(logout.body, null);
    assert.equal((await request(baseUrl, '/api/auth/me', { headers: auth(refreshed.body) })).response.status, 401);
  });
});

test('管理员可完整维护组织、门店、分类、菜谱版本和工作流版本', async () => {
  await withServer(async (baseUrl) => {
    const admin = await login(baseUrl, 'admin', 'admin123');
    const headers = auth(admin);

    const store = await request(baseUrl, '/api/admin/stores', {
      method: 'POST', headers, body: JSON.stringify({ name: '昊食测试分店', contact: '021-10000000', businessHours: { start: '08:00', end: '22:00' } })
    });
    assert.equal(store.response.status, 201);
    const updatedStore = await request(baseUrl, `/api/admin/stores/${store.body.id}`, {
      method: 'PUT', headers, body: JSON.stringify({ name: '昊食测试分店二期', status: 'OPEN', contact: '021-10000001' })
    });
    assert.equal(updatedStore.body.name, '昊食测试分店二期');

    const category = await request(baseUrl, '/api/admin/categories', {
      method: 'POST', headers, body: JSON.stringify({ name: '测试分类', sortNo: 50 })
    });
    assert.equal(category.response.status, 201);
    const updatedCategory = await request(baseUrl, `/api/admin/categories/${category.body.id}`, {
      method: 'PUT', headers, body: JSON.stringify({ name: '测试分类已更新', sortNo: 51, status: 'ACTIVE' })
    });
    assert.equal(updatedCategory.body.name, '测试分类已更新');

    const group = await request(baseUrl, '/api/admin/handling-groups', {
      method: 'POST', headers, body: JSON.stringify({ name: '测试处理组', storeId: 'store-main', terminalTypes: ['ANDROID_B', 'PC'] })
    });
    assert.equal(group.response.status, 201);
    const roles = await request(baseUrl, '/api/admin/roles', { headers });
    const handlerRole = roles.body.find((role) => role.code === 'HANDLER');
    const user = await request(baseUrl, '/api/admin/users', {
      method: 'POST', headers,
      body: JSON.stringify({ account: 'workflowtester', password: 'test1234', name: '流程测试员', userType: 'MERCHANT', roleId: handlerRole.id, storeIds: ['store-main'], groupId: group.body.id })
    });
    assert.equal(user.response.status, 201);

    const bootstrap = await request(baseUrl, '/api/bootstrap', { headers });
    const dish = bootstrap.body.dishes[0];
    const originalVersion = dish.recipeVersion;
    const draftSteps = [{ title: '测试备料', instruction: '按照测试标准完成备料。', durationMin: 3 }];
    assert.equal((await request(baseUrl, `/api/admin/dishes/${dish.id}/recipe-draft`, {
      method: 'PUT', headers, body: JSON.stringify({ steps: draftSteps })
    })).response.status, 200);
    const published = await request(baseUrl, `/api/admin/dishes/${dish.id}/recipe-publish`, { method: 'POST', headers });
    assert.equal(published.body.versionNo, originalVersion + 1);
    assert.equal(published.body.steps[0].instruction, draftSteps[0].instruction);

    const workflow = await request(baseUrl, '/api/admin/workflows', {
      method: 'POST', headers,
      body: JSON.stringify({ name: '测试分类流程', storeId: 'store-main', categoryId: dish.category_id, priority: 999, groupId: group.body.id, candidateIds: [user.body.id] })
    });
    assert.equal(workflow.response.status, 201);
    const simulation = await request(baseUrl, `/api/admin/workflows/${workflow.body.id}/simulate`, {
      method: 'POST', headers, body: JSON.stringify({ items: [{ dishId: dish.id }] })
    });
    assert.equal(simulation.body.matched, true);
    assert.equal(simulation.body.results[0].workflow.id, workflow.body.id);

    const republished = await request(baseUrl, `/api/admin/workflows/${workflow.body.id}`, {
      method: 'PUT', headers, body: JSON.stringify({ name: '测试分类流程 V2', candidateIds: [user.body.id] })
    });
    assert.equal(republished.body.version_no, 2);
    const audits = await request(baseUrl, '/api/admin/audit-logs', { headers });
    assert.ok(audits.body.some((item) => item.action === 'WORKFLOW_PUBLISH'));
    assert.ok(audits.body.some((item) => item.action === 'RECIPE_PUBLISH'));
  });
});

test('顾客混合下单后由后厨与饮品台分别履约，可靠事件最终发布', async () => {
  await withServer(async (baseUrl) => {
    const customer = await login(baseUrl, 'customer');
    const kitchen = await login(baseUrl, 'xiaolin');
    const drinkWorker = await login(baseUrl, 'zhoushifu');
    const admin = await login(baseUrl, 'admin', 'admin123');
    const menu = await request(baseUrl, '/api/bootstrap', { headers: auth(customer) });
    const hotDish = menu.body.dishes.find((dish) => dish.category === '热菜');
    const drink = menu.body.dishes.find((dish) => dish.category === '饮品');

    const created = await request(baseUrl, '/api/c/orders', {
      method: 'POST', headers: auth(customer, { 'Idempotency-Key': 'full-order-flow' }),
      body: JSON.stringify({ customerName: '演示顾客', orderType: 'DINE_IN', note: '少辣', items: [{ dishId: hotDish.id, quantity: 1 }, { dishId: drink.id, quantity: 2 }] })
    });
    assert.equal(created.response.status, 201);
    assert.equal(created.body.routes.length, 2);

    const kitchenList = await request(baseUrl, '/api/b/work-orders', { headers: auth(kitchen) });
    const drinkList = await request(baseUrl, '/api/b/work-orders', { headers: auth(drinkWorker) });
    const kitchenOrder = kitchenList.body.find((item) => item.order_id === created.body.id);
    const drinkOrder = drinkList.body.find((item) => item.order_id === created.body.id);
    assert.ok(kitchenOrder);
    assert.ok(drinkOrder);

    const acceptedKitchen = await request(baseUrl, `/api/b/work-orders/${kitchenOrder.id}/accept`, {
      method: 'POST', headers: auth(kitchen), body: JSON.stringify({ version: kitchenOrder.version })
    });
    const acceptedDrink = await request(baseUrl, `/api/b/work-orders/${drinkOrder.id}/accept`, {
      method: 'POST', headers: auth(drinkWorker), body: JSON.stringify({ version: drinkOrder.version })
    });
    assert.equal(acceptedKitchen.response.status, 200);
    assert.equal(acceptedDrink.response.status, 200);

    await request(baseUrl, `/api/b/work-orders/${kitchenOrder.id}/complete`, { method: 'POST', headers: auth(kitchen), body: '{}' });
    const completedDrink = await request(baseUrl, `/api/b/work-orders/${drinkOrder.id}/complete`, { method: 'POST', headers: auth(drinkWorker), body: '{}' });
    assert.equal(completedDrink.response.status, 200);
    const completedOrder = await request(baseUrl, `/api/c/orders/${created.body.id}`, { headers: auth(customer) });
    assert.equal(completedOrder.body.status, 'COMPLETED');
    assert.deepEqual(completedOrder.body.timeline.map((item) => item.toStatus), ['PENDING_ACCEPTANCE', 'PROCESSING', 'COMPLETED']);

    await delay(750);
    const outbox = await request(baseUrl, '/api/admin/outbox', { headers: auth(admin) });
    const notifications = await request(baseUrl, '/api/admin/notification-logs', { headers: auth(admin) });
    assert.ok(outbox.body.length >= 5);
    assert.ok(outbox.body.every((event) => event.status === 'PUBLISHED'));
    assert.ok(notifications.body.some((item) => item.status === 'SENT'));
  });
});

test('异常工单支持恢复和人工重路由，管理员可带原因取消订单', async () => {
  await withServer(async (baseUrl) => {
    const customer = await login(baseUrl, 'customer');
    const workerA = await login(baseUrl, 'xiaolin');
    const workerB = await login(baseUrl, 'ajie');
    const admin = await login(baseUrl, 'admin', 'admin123');
    const bootstrap = await request(baseUrl, '/api/bootstrap', { headers: auth(customer) });
    const hotDish = bootstrap.body.dishes.find((dish) => dish.category === '热菜');

    async function createOrder(key) {
      return request(baseUrl, '/api/c/orders', {
        method: 'POST', headers: auth(customer, { 'Idempotency-Key': key }),
        body: JSON.stringify({ items: [{ dishId: hotDish.id, quantity: 1 }] })
      });
    }

    const first = await createOrder('restore-order');
    let workOrders = await request(baseUrl, '/api/b/work-orders', { headers: auth(workerA) });
    const firstWork = workOrders.body.find((item) => item.order_id === first.body.id);
    await request(baseUrl, `/api/b/work-orders/${firstWork.id}/accept`, { method: 'POST', headers: auth(workerA), body: JSON.stringify({ version: firstWork.version }) });
    await request(baseUrl, `/api/b/work-orders/${firstWork.id}/report-exception`, { method: 'POST', headers: auth(workerA), body: JSON.stringify({ reason: '原料需要复核' }) });
    const restored = await request(baseUrl, `/api/admin/work-orders/${firstWork.id}/restore`, { method: 'POST', headers: auth(admin), body: '{}' });
    assert.equal(restored.body.status, 'PROCESSING');
    assert.equal((await request(baseUrl, `/api/b/work-orders/${firstWork.id}/complete`, { method: 'POST', headers: auth(workerA), body: '{}' })).response.status, 200);

    const second = await createOrder('reroute-order');
    workOrders = await request(baseUrl, '/api/b/work-orders', { headers: auth(workerA) });
    const secondWork = workOrders.body.find((item) => item.order_id === second.body.id);
    await request(baseUrl, `/api/b/work-orders/${secondWork.id}/accept`, { method: 'POST', headers: auth(workerA), body: JSON.stringify({ version: secondWork.version }) });
    await request(baseUrl, `/api/b/work-orders/${secondWork.id}/report-exception`, { method: 'POST', headers: auth(workerA), body: JSON.stringify({ reason: '设备故障' }) });
    const rerouted = await request(baseUrl, `/api/admin/orders/${second.body.id}/reroute`, {
      method: 'POST', headers: auth(admin), body: JSON.stringify({ groupId: 'group-kitchen', candidateIds: ['worker-b'], reason: '切换处理人' })
    });
    assert.equal(rerouted.body.status, 'PENDING_ACCEPTANCE');
    const workerBList = await request(baseUrl, '/api/b/work-orders', { headers: auth(workerB) });
    const reroutedWork = workerBList.body.find((item) => item.order_id === second.body.id && item.status === 'PENDING');
    assert.ok(reroutedWork);
    await request(baseUrl, `/api/b/work-orders/${reroutedWork.id}/accept`, { method: 'POST', headers: auth(workerB), body: JSON.stringify({ version: reroutedWork.version }) });
    await request(baseUrl, `/api/b/work-orders/${reroutedWork.id}/complete`, { method: 'POST', headers: auth(workerB), body: '{}' });
    assert.equal((await request(baseUrl, `/api/c/orders/${second.body.id}`, { headers: auth(customer) })).body.status, 'COMPLETED');

    const third = await createOrder('admin-cancel-order');
    const canceled = await request(baseUrl, `/api/admin/orders/${third.body.id}/cancel`, {
      method: 'POST', headers: auth(admin), body: JSON.stringify({ reason: '门店临时闭店' })
    });
    assert.equal(canceled.body.status, 'CANCELED');
    assert.equal(canceled.body.timeline.at(-1).reason, '门店临时闭店');
  });
});
