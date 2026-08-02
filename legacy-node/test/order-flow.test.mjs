import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createMealServer } from '../src/server-app.mjs';

async function startTestServer() {
  const app = createMealServer({ dbPath: ':memory:', allowLegacyAuth: true });
  app.server.listen(0, '127.0.0.1');
  await once(app.server, 'listening');
  const address = app.server.address();
  return {
    app,
    baseUrl: `http://127.0.0.1:${address.port}`,
    async close() {
      app.server.close();
      await once(app.server, 'close');
      app.close();
    }
  };
}

async function request(baseUrl, path, options = {}) {
  const response = await fetch(`${baseUrl}${path}`, {
    ...options,
    headers: { 'Content-Type': 'application/json', ...options.headers }
  });
  return { response, body: await response.json() };
}

test('订单同时推送给多个候选人，只有一人可以抢单并完成', async () => {
  const server = await startTestServer();
  try {
    const bootstrap = await request(server.baseUrl, '/api/bootstrap');
    const dish = bootstrap.body.dishes[0];
    const created = await request(server.baseUrl, '/api/orders', {
      method: 'POST',
      body: JSON.stringify({
        customerId: 'customer-test',
        customerName: '测试顾客',
        items: [{ dishId: dish.id, quantity: 2 }]
      })
    });
    assert.equal(created.response.status, 201);
    assert.equal(created.body.status, 'PENDING_ACCEPTANCE');

    const [workerA, workerB] = await Promise.all([
      request(server.baseUrl, '/api/work-orders?workerId=worker-a'),
      request(server.baseUrl, '/api/work-orders?workerId=worker-b')
    ]);
    assert.equal(workerA.body.length, 1);
    assert.equal(workerB.body.length, 1);
    assert.equal(workerA.body[0].id, workerB.body[0].id);
    assert.equal(workerA.body[0].items[0].recipe.length, dish.steps.length);

    const workOrderId = workerA.body[0].id;
    const attempts = await Promise.all([
      request(server.baseUrl, `/api/work-orders/${workOrderId}/accept`, { method: 'POST', body: JSON.stringify({ workerId: 'worker-a' }) }),
      request(server.baseUrl, `/api/work-orders/${workOrderId}/accept`, { method: 'POST', body: JSON.stringify({ workerId: 'worker-b' }) })
    ]);
    const winner = attempts.find((attempt) => attempt.response.status === 200);
    const loser = attempts.find((attempt) => attempt.response.status === 409);
    assert.ok(winner);
    assert.equal(loser.body.code, 'WORK_ORDER_ALREADY_ACCEPTED');

    const completed = await request(server.baseUrl, `/api/work-orders/${workOrderId}/complete`, {
      method: 'POST',
      body: JSON.stringify({ workerId: winner.body.assignee_id })
    });
    assert.equal(completed.response.status, 200);
    assert.equal(completed.body.status, 'COMPLETED');

    const orders = await request(server.baseUrl, '/api/orders?customerId=customer-test');
    assert.equal(orders.body[0].status, 'COMPLETED');
  } finally {
    await server.close();
  }
});

test('修改菜品步骤不会改变已创建工单中的步骤快照', async () => {
  const server = await startTestServer();
  try {
    const bootstrap = await request(server.baseUrl, '/api/bootstrap');
    const dish = bootstrap.body.dishes[0];
    const originalInstruction = dish.steps[0].instruction;
    await request(server.baseUrl, '/api/orders', {
      method: 'POST',
      body: JSON.stringify({ customerId: 'snapshot-test', customerName: '快照测试', items: [{ dishId: dish.id, quantity: 1 }] })
    });
    const workOrders = await request(server.baseUrl, '/api/work-orders?workerId=worker-a');

    const updatedDish = {
      ...dish,
      steps: [{ title: '新版第一步', instruction: '这是发布后的新制作说明。', durationMin: 9 }]
    };
    const updated = await request(server.baseUrl, `/api/dishes/${dish.id}`, {
      method: 'PUT',
      body: JSON.stringify(updatedDish)
    });
    assert.equal(updated.response.status, 200);
    assert.equal(updated.body.steps[0].title, '新版第一步');

    const unchangedWorkOrders = await request(server.baseUrl, '/api/work-orders?workerId=worker-a');
    const unchanged = unchangedWorkOrders.body.find((item) => item.id === workOrders.body[0].id);
    assert.equal(unchanged.items[0].recipe[0].instruction, originalInstruction);
  } finally {
    await server.close();
  }
});
