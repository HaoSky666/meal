import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createMealServer } from '../src/server-app.mjs';

async function withServer(run) {
  const app = createMealServer({ dbPath: ':memory:', allowLegacyAuth: true });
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
  const response = await fetch(`${baseUrl}${path}`, {
    ...options,
    headers: { 'Content-Type': 'application/json', ...options.headers }
  });
  return { response, body: await response.json() };
}

test('饮品与热菜混合订单按规则拆单并在全部完成后聚合', async () => {
  await withServer(async (baseUrl) => {
    const bootstrap = await request(baseUrl, '/api/bootstrap');
    const hotDish = bootstrap.body.dishes.find((dish) => dish.category === '热菜');
    const drink = bootstrap.body.dishes.find((dish) => dish.category === '饮品');
    const created = await request(baseUrl, '/api/c/orders', {
      method: 'POST',
      headers: { 'x-user-id': 'customer-mixed', 'Idempotency-Key': 'mixed-order-1' },
      body: JSON.stringify({ customerName: '混合订单顾客', items: [{ dishId: hotDish.id, quantity: 1 }, { dishId: drink.id, quantity: 2 }] })
    });
    assert.equal(created.response.status, 201);
    assert.equal(created.body.routes.length, 2);

    const kitchenList = await request(baseUrl, '/api/b/work-orders', { headers: { 'x-user-id': 'worker-a' } });
    const drinkList = await request(baseUrl, '/api/b/work-orders', { headers: { 'x-user-id': 'worker-c' } });
    assert.equal(kitchenList.body.length, 1);
    assert.equal(drinkList.body.length, 1);
    assert.notEqual(kitchenList.body[0].id, drinkList.body[0].id);
    assert.equal(kitchenList.body[0].items[0].dish_name, hotDish.name);
    assert.equal(drinkList.body[0].items[0].dish_name, drink.name);

    const acceptedKitchen = await request(baseUrl, `/api/b/work-orders/${kitchenList.body[0].id}/accept`, {
      method: 'POST', headers: { 'x-user-id': 'worker-a' }, body: JSON.stringify({ version: 0 })
    });
    await request(baseUrl, `/api/b/work-orders/${acceptedKitchen.body.id}/complete`, {
      method: 'POST', headers: { 'x-user-id': 'worker-a' }, body: '{}'
    });
    let order = await request(baseUrl, `/api/c/orders/${created.body.id}`, { headers: { 'x-user-id': 'customer-mixed' } });
    assert.equal(order.body.status, 'PROCESSING');

    const acceptedDrink = await request(baseUrl, `/api/b/work-orders/${drinkList.body[0].id}/accept`, {
      method: 'POST', headers: { 'x-user-id': 'worker-c' }, body: JSON.stringify({ version: 0 })
    });
    await request(baseUrl, `/api/b/work-orders/${acceptedDrink.body.id}/complete`, {
      method: 'POST', headers: { 'x-user-id': 'worker-c' }, body: '{}'
    });
    order = await request(baseUrl, `/api/c/orders/${created.body.id}`, { headers: { 'x-user-id': 'customer-mixed' } });
    assert.equal(order.body.status, 'COMPLETED');
    assert.deepEqual(order.body.timeline.map((item) => item.toStatus), ['PENDING_ACCEPTANCE', 'PROCESSING', 'COMPLETED']);
  });
});

test('幂等键返回同一订单且服务端重新计算价格', async () => {
  await withServer(async (baseUrl, app) => {
    const menu = await request(baseUrl, '/api/dishes');
    const dish = menu.body[0];
    const options = {
      method: 'POST',
      headers: { 'x-user-id': 'customer-idempotent', 'Idempotency-Key': 'same-request' },
      body: JSON.stringify({ totalAmount: 1, items: [{ dishId: dish.id, quantity: 2 }] })
    };
    const first = await request(baseUrl, '/api/c/orders', options);
    const second = await request(baseUrl, '/api/c/orders', options);
    assert.equal(first.response.status, 201);
    assert.equal(second.response.status, 200);
    assert.equal(first.body.id, second.body.id);
    assert.equal(first.body.total_amount, dish.price * 2);
    assert.equal(app.db.prepare('SELECT COUNT(*) AS total FROM orders').get().total, 1);
  });
});

test('工单按版本原子抢单并拒绝跨租户访问', async () => {
  await withServer(async (baseUrl) => {
    const menu = await request(baseUrl, '/api/dishes');
    await request(baseUrl, '/api/c/orders', {
      method: 'POST', headers: { 'x-user-id': 'customer-scope', 'Idempotency-Key': 'scope-order' },
      body: JSON.stringify({ items: [{ dishId: menu.body[0].id, quantity: 1 }] })
    });
    const list = await request(baseUrl, '/api/b/work-orders', { headers: { 'x-user-id': 'worker-a' } });
    const conflict = await request(baseUrl, `/api/b/work-orders/${list.body[0].id}/accept`, {
      method: 'POST', headers: { 'x-user-id': 'worker-a' }, body: JSON.stringify({ version: 9 })
    });
    assert.equal(conflict.response.status, 409);
    assert.equal(conflict.body.code, 'VERSION_CONFLICT');

    const foreignOrders = await request(baseUrl, '/api/orders', { headers: { 'x-tenant-id': 'tenant-foreign' } });
    const foreignWorkOrders = await request(baseUrl, '/api/work-orders?workerId=worker-a', { headers: { 'x-tenant-id': 'tenant-foreign' } });
    assert.deepEqual(foreignOrders.body, []);
    assert.deepEqual(foreignWorkOrders.body, []);
  });
});

test('取消订单会关闭待处理工单且增量同步返回可靠事件', async () => {
  await withServer(async (baseUrl) => {
    const menu = await request(baseUrl, '/api/dishes');
    const created = await request(baseUrl, '/api/c/orders', {
      method: 'POST', headers: { 'x-user-id': 'customer-cancel', 'Idempotency-Key': 'cancel-order' },
      body: JSON.stringify({ items: [{ dishId: menu.body[0].id, quantity: 1 }] })
    });
    const canceled = await request(baseUrl, `/api/c/orders/${created.body.id}/cancel`, {
      method: 'POST', headers: { 'x-user-id': 'customer-cancel' }, body: JSON.stringify({ reason: '临时有事' })
    });
    assert.equal(canceled.body.status, 'CANCELED');
    const pending = await request(baseUrl, '/api/b/work-orders?status=PENDING', { headers: { 'x-user-id': 'worker-a' } });
    assert.equal(pending.body.length, 0);
    const sync = await request(baseUrl, '/api/b/sync?cursor=0', { headers: { 'x-user-id': 'worker-a' } });
    assert.ok(sync.body.cursor > 0);
    assert.ok(sync.body.events.some((event) => event.event_type === 'ORDER_CANCELED'));
  });
});
