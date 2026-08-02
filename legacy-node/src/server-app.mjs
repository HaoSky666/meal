import { createServer } from 'node:http';
import { DatabaseSync } from 'node:sqlite';
import { existsSync, mkdirSync, readFileSync } from 'node:fs';
import { dirname, extname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createHash, randomBytes, randomUUID, scryptSync, timingSafeEqual } from 'node:crypto';

const projectRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const DEFAULT_TENANT = 'tenant-demo';
const DEFAULT_STORE = 'store-main';

function now() {
  return new Date().toISOString();
}

function parseJson(value, fallback = null) {
  try {
    return JSON.parse(value);
  } catch {
    return fallback;
  }
}

function hashPassword(password, salt = randomBytes(16).toString('hex')) {
  return `${salt}:${scryptSync(password, salt, 64).toString('hex')}`;
}

function verifyPassword(password, stored) {
  const [salt, expectedHex] = String(stored || '').split(':');
  if (!salt || !expectedHex) return false;
  const actual = scryptSync(password, salt, 64);
  const expected = Buffer.from(expectedHex, 'hex');
  return actual.length === expected.length && timingSafeEqual(actual, expected);
}

function hashToken(token) {
  return createHash('sha256').update(token).digest('hex');
}

function createToken() {
  return randomBytes(32).toString('base64url');
}

function json(res, status, data) {
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8' });
  res.end(JSON.stringify(data));
}

async function readJson(req) {
  let body = '';
  for await (const chunk of req) {
    body += chunk;
    if (body.length > 1024 * 1024) throw new Error('请求内容过大');
  }
  return body ? JSON.parse(body) : {};
}

function migrateLegacySchema(db) {
  const orderTable = db.prepare("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'orders'").get();
  if (!orderTable) return;
  const columns = db.prepare("PRAGMA table_info('orders')").all().map((item) => item.name);
  if (columns.includes('tenant_id')) return;
  const tables = ['dishes', 'recipe_steps', 'workers', 'workflows', 'workflow_candidates', 'orders', 'order_items', 'work_orders', 'work_order_candidates'];
  db.exec('PRAGMA foreign_keys = OFF');
  for (const table of tables) {
    const exists = db.prepare("SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?").get(table);
    if (exists) db.exec(`ALTER TABLE ${table} RENAME TO legacy_${table}`);
  }
  db.exec('PRAGMA foreign_keys = ON');
}

function createSchema(db) {
  db.exec(`
    PRAGMA foreign_keys = ON;
    PRAGMA journal_mode = WAL;

    CREATE TABLE IF NOT EXISTS tenants (
      id TEXT PRIMARY KEY, name TEXT NOT NULL, status TEXT NOT NULL, created_at TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS stores (
      id TEXT PRIMARY KEY, tenant_id TEXT NOT NULL REFERENCES tenants(id), name TEXT NOT NULL,
      status TEXT NOT NULL, business_hours TEXT NOT NULL, contact TEXT NOT NULL DEFAULT '', pickup_note TEXT NOT NULL DEFAULT ''
    );
    CREATE TABLE IF NOT EXISTS roles (
      id TEXT PRIMARY KEY, tenant_id TEXT NOT NULL, code TEXT NOT NULL, name TEXT NOT NULL,
      permissions TEXT NOT NULL, data_scope TEXT NOT NULL, UNIQUE(tenant_id, code)
    );
    CREATE TABLE IF NOT EXISTS users (
      id TEXT PRIMARY KEY, tenant_id TEXT NOT NULL, account TEXT NOT NULL, mobile TEXT,
      name TEXT NOT NULL, password_hash TEXT NOT NULL, user_type TEXT NOT NULL, role_id TEXT NOT NULL REFERENCES roles(id),
      status TEXT NOT NULL, created_at TEXT NOT NULL, updated_at TEXT NOT NULL, UNIQUE(tenant_id, account)
    );
    CREATE TABLE IF NOT EXISTS user_stores (
      tenant_id TEXT NOT NULL, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      store_id TEXT NOT NULL REFERENCES stores(id) ON DELETE CASCADE, PRIMARY KEY(user_id, store_id)
    );
    CREATE TABLE IF NOT EXISTS sessions (
      id TEXT PRIMARY KEY, tenant_id TEXT NOT NULL, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      access_token_hash TEXT NOT NULL UNIQUE, refresh_token_hash TEXT NOT NULL UNIQUE,
      access_expires_at TEXT NOT NULL, refresh_expires_at TEXT NOT NULL, revoked_at TEXT,
      device TEXT NOT NULL DEFAULT '', ip TEXT NOT NULL DEFAULT '', created_at TEXT NOT NULL, last_seen_at TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS handling_groups (
      id TEXT PRIMARY KEY, tenant_id TEXT NOT NULL, store_id TEXT NOT NULL REFERENCES stores(id),
      name TEXT NOT NULL, terminal_types TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS workers (
      id TEXT PRIMARY KEY, tenant_id TEXT NOT NULL, store_id TEXT NOT NULL, name TEXT NOT NULL,
      group_id TEXT NOT NULL REFERENCES handling_groups(id), group_name TEXT NOT NULL, permissions TEXT NOT NULL DEFAULT '[]', status TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS dish_categories (
      id TEXT PRIMARY KEY, tenant_id TEXT NOT NULL, name TEXT NOT NULL, sort_no INTEGER NOT NULL DEFAULT 0, status TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS dishes (
      id INTEGER PRIMARY KEY AUTOINCREMENT, tenant_id TEXT NOT NULL, category_id TEXT NOT NULL,
      name TEXT NOT NULL, category TEXT NOT NULL, price INTEGER NOT NULL CHECK(price >= 0),
      description TEXT NOT NULL DEFAULT '', image TEXT NOT NULL DEFAULT '', status TEXT NOT NULL DEFAULT 'ON_SALE', updated_at TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS recipe_versions (
      id TEXT PRIMARY KEY, tenant_id TEXT NOT NULL, dish_id INTEGER NOT NULL REFERENCES dishes(id) ON DELETE CASCADE,
      version_no INTEGER NOT NULL, status TEXT NOT NULL, published_at TEXT NOT NULL, UNIQUE(dish_id, version_no)
    );
    CREATE TABLE IF NOT EXISTS recipe_steps (
      id INTEGER PRIMARY KEY AUTOINCREMENT, tenant_id TEXT NOT NULL, recipe_version_id TEXT NOT NULL REFERENCES recipe_versions(id) ON DELETE CASCADE,
      dish_id INTEGER NOT NULL REFERENCES dishes(id) ON DELETE CASCADE, step_no INTEGER NOT NULL,
      title TEXT NOT NULL, instruction TEXT NOT NULL, duration_min INTEGER NOT NULL DEFAULT 0, media_url TEXT NOT NULL DEFAULT '',
      UNIQUE(recipe_version_id, step_no)
    );
    CREATE TABLE IF NOT EXISTS recipe_drafts (
      tenant_id TEXT NOT NULL, dish_id INTEGER NOT NULL REFERENCES dishes(id) ON DELETE CASCADE,
      steps_json TEXT NOT NULL, updated_by TEXT, updated_at TEXT NOT NULL, PRIMARY KEY(tenant_id, dish_id)
    );
    CREATE TABLE IF NOT EXISTS store_dishes (
      tenant_id TEXT NOT NULL, store_id TEXT NOT NULL REFERENCES stores(id), dish_id INTEGER NOT NULL REFERENCES dishes(id),
      price_override INTEGER, sale_status TEXT NOT NULL, PRIMARY KEY(store_id, dish_id)
    );
    CREATE TABLE IF NOT EXISTS workflows (
      id INTEGER PRIMARY KEY AUTOINCREMENT, tenant_id TEXT NOT NULL, store_id TEXT NOT NULL, name TEXT NOT NULL,
      category_id TEXT, priority INTEGER NOT NULL, group_id TEXT NOT NULL, active INTEGER NOT NULL DEFAULT 1,
      version_no INTEGER NOT NULL DEFAULT 1, is_default INTEGER NOT NULL DEFAULT 0, updated_at TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS workflow_candidates (
      workflow_id INTEGER NOT NULL REFERENCES workflows(id) ON DELETE CASCADE, worker_id TEXT NOT NULL REFERENCES workers(id),
      PRIMARY KEY(workflow_id, worker_id)
    );
    CREATE TABLE IF NOT EXISTS orders (
      id TEXT PRIMARY KEY, order_no TEXT NOT NULL UNIQUE, tenant_id TEXT NOT NULL, store_id TEXT NOT NULL,
      customer_id TEXT NOT NULL, customer_name TEXT NOT NULL, order_type TEXT NOT NULL, note TEXT NOT NULL DEFAULT '',
      status TEXT NOT NULL, total_amount INTEGER NOT NULL, idempotency_key TEXT NOT NULL,
      created_at TEXT NOT NULL, updated_at TEXT NOT NULL, UNIQUE(tenant_id, customer_id, idempotency_key)
    );
    CREATE TABLE IF NOT EXISTS order_items (
      id INTEGER PRIMARY KEY AUTOINCREMENT, tenant_id TEXT NOT NULL, order_id TEXT NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
      dish_id INTEGER NOT NULL, category_id TEXT NOT NULL, dish_name TEXT NOT NULL, unit_price INTEGER NOT NULL,
      quantity INTEGER NOT NULL, snapshot_json TEXT NOT NULL, recipe_snapshot TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS order_status_history (
      id INTEGER PRIMARY KEY AUTOINCREMENT, tenant_id TEXT NOT NULL, order_id TEXT NOT NULL,
      from_status TEXT, to_status TEXT NOT NULL, operator_id TEXT, reason TEXT NOT NULL DEFAULT '', created_at TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS work_orders (
      id TEXT PRIMARY KEY, tenant_id TEXT NOT NULL, store_id TEXT NOT NULL, order_id TEXT NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
      workflow_id INTEGER, rule_version INTEGER, group_id TEXT NOT NULL, status TEXT NOT NULL,
      assignee_id TEXT, assignee_name TEXT, version INTEGER NOT NULL DEFAULT 0, required INTEGER NOT NULL DEFAULT 1,
      created_at TEXT NOT NULL, accepted_at TEXT, completed_at TEXT, exception_reason TEXT
    );
    CREATE TABLE IF NOT EXISTS work_order_candidates (
      tenant_id TEXT NOT NULL, work_order_id TEXT NOT NULL REFERENCES work_orders(id) ON DELETE CASCADE,
      worker_id TEXT NOT NULL REFERENCES workers(id), PRIMARY KEY(work_order_id, worker_id)
    );
    CREATE TABLE IF NOT EXISTS work_order_items (
      tenant_id TEXT NOT NULL, work_order_id TEXT NOT NULL REFERENCES work_orders(id) ON DELETE CASCADE,
      order_item_id INTEGER NOT NULL REFERENCES order_items(id), quantity INTEGER NOT NULL, PRIMARY KEY(work_order_id, order_item_id)
    );
    CREATE TABLE IF NOT EXISTS route_records (
      id INTEGER PRIMARY KEY AUTOINCREMENT, tenant_id TEXT NOT NULL, order_id TEXT NOT NULL, work_order_id TEXT NOT NULL,
      workflow_id INTEGER, workflow_version INTEGER, rule_name TEXT NOT NULL, target_json TEXT NOT NULL, reason_json TEXT NOT NULL, created_at TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS outbox_events (
      id INTEGER PRIMARY KEY AUTOINCREMENT, tenant_id TEXT NOT NULL, aggregate_id TEXT NOT NULL, event_type TEXT NOT NULL,
      payload TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'PENDING', retry_count INTEGER NOT NULL DEFAULT 0,
      next_retry_at TEXT, created_at TEXT NOT NULL, published_at TEXT
    );
    CREATE TABLE IF NOT EXISTS audit_logs (
      id INTEGER PRIMARY KEY AUTOINCREMENT, tenant_id TEXT NOT NULL, operator_id TEXT, action TEXT NOT NULL,
      target_type TEXT NOT NULL, target_id TEXT NOT NULL, before_json TEXT, after_json TEXT, ip TEXT, created_at TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS notification_logs (
      id INTEGER PRIMARY KEY AUTOINCREMENT, tenant_id TEXT NOT NULL, event_id INTEGER NOT NULL,
      channel TEXT NOT NULL, receiver_id TEXT, status TEXT NOT NULL, error_message TEXT,
      retry_count INTEGER NOT NULL DEFAULT 0, created_at TEXT NOT NULL, updated_at TEXT NOT NULL
    );
    CREATE INDEX IF NOT EXISTS idx_orders_scope ON orders(tenant_id, store_id, status, created_at DESC);
    CREATE INDEX IF NOT EXISTS idx_orders_customer ON orders(tenant_id, customer_id, created_at DESC);
    CREATE INDEX IF NOT EXISTS idx_work_orders_status ON work_orders(tenant_id, store_id, status, created_at DESC);
    CREATE INDEX IF NOT EXISTS idx_candidates_worker ON work_order_candidates(tenant_id, worker_id, work_order_id);
    CREATE INDEX IF NOT EXISTS idx_outbox_status ON outbox_events(status, id);
  `);
}

function addRecipeVersion(db, tenantId, dishId, steps) {
  const versionNo = Number(db.prepare('SELECT COALESCE(MAX(version_no), 0) AS value FROM recipe_versions WHERE dish_id = ?').get(dishId).value) + 1;
  const versionId = randomUUID();
  const timestamp = now();
  db.prepare('INSERT INTO recipe_versions(id, tenant_id, dish_id, version_no, status, published_at) VALUES (?, ?, ?, ?, ?, ?)').run(versionId, tenantId, dishId, versionNo, 'PUBLISHED', timestamp);
  const insert = db.prepare('INSERT INTO recipe_steps(tenant_id, recipe_version_id, dish_id, step_no, title, instruction, duration_min, media_url) VALUES (?, ?, ?, ?, ?, ?, ?, ?)');
  steps.forEach((step, index) => insert.run(tenantId, versionId, dishId, index + 1, step.title.trim(), step.instruction.trim(), Math.max(0, Number(step.durationMin) || 0), step.mediaUrl?.trim() || ''));
  return { versionId, versionNo };
}

function seedIdentityForExistingDatabase(db) {
  if (db.prepare('SELECT COUNT(*) AS total FROM roles').get().total) return;
  const timestamp = now();
  const permissions = {
    TENANT_ADMIN: ['STORE_MANAGE', 'USER_MANAGE', 'ROLE_MANAGE', 'DISH_MANAGE', 'WORKFLOW_MANAGE', 'ORDER_MANAGE', 'WORK_ORDER_HANDLE', 'AUDIT_VIEW', 'MONITOR_VIEW'],
    STORE_ADMIN: ['DISH_MANAGE', 'WORKFLOW_MANAGE', 'ORDER_MANAGE', 'WORK_ORDER_HANDLE', 'AUDIT_VIEW'],
    HANDLER: ['WORK_ORDER_HANDLE'],
    CUSTOMER: ['ORDER_CREATE', 'ORDER_VIEW_SELF']
  };
  const addRole = db.prepare('INSERT INTO roles(id, tenant_id, code, name, permissions, data_scope) VALUES (?, ?, ?, ?, ?, ?)');
  addRole.run('role-admin', DEFAULT_TENANT, 'TENANT_ADMIN', '租户管理员', JSON.stringify(permissions.TENANT_ADMIN), 'TENANT');
  addRole.run('role-store-admin', DEFAULT_TENANT, 'STORE_ADMIN', '店铺管理员', JSON.stringify(permissions.STORE_ADMIN), 'STORE');
  addRole.run('role-handler', DEFAULT_TENANT, 'HANDLER', '处理员', JSON.stringify(permissions.HANDLER), 'GROUP');
  addRole.run('role-customer', DEFAULT_TENANT, 'CUSTOMER', '顾客', JSON.stringify(permissions.CUSTOMER), 'SELF');
  const addUser = db.prepare('INSERT INTO users(id, tenant_id, account, mobile, name, password_hash, user_type, role_id, status, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)');
  addUser.run('admin-demo', DEFAULT_TENANT, 'admin', '13800000001', '系统管理员', hashPassword('admin123'), 'ADMIN', 'role-admin', 'ACTIVE', timestamp, timestamp);
  addUser.run('worker-a', DEFAULT_TENANT, 'xiaolin', '13800000002', '小林', hashPassword('demo123'), 'MERCHANT', 'role-store-admin', 'ACTIVE', timestamp, timestamp);
  addUser.run('worker-b', DEFAULT_TENANT, 'ajie', '13800000003', '阿杰', hashPassword('demo123'), 'MERCHANT', 'role-handler', 'ACTIVE', timestamp, timestamp);
  addUser.run('worker-c', DEFAULT_TENANT, 'zhoushifu', '13800000004', '周师傅', hashPassword('demo123'), 'MERCHANT', 'role-store-admin', 'ACTIVE', timestamp, timestamp);
  addUser.run('customer-demo', DEFAULT_TENANT, 'customer', '13800000000', '演示顾客', hashPassword('demo123'), 'CUSTOMER', 'role-customer', 'ACTIVE', timestamp, timestamp);
  const addUserStore = db.prepare('INSERT INTO user_stores(tenant_id, user_id, store_id) VALUES (?, ?, ?)');
  ['admin-demo', 'worker-a', 'worker-b', 'worker-c'].forEach((userId) => addUserStore.run(DEFAULT_TENANT, userId, DEFAULT_STORE));
}

function seed(db) {
  if (db.prepare('SELECT COUNT(*) AS total FROM tenants').get().total) {
    seedIdentityForExistingDatabase(db);
    return;
  }
  const timestamp = now();
  db.prepare('INSERT INTO tenants(id, name, status, created_at) VALUES (?, ?, ?, ?)').run(DEFAULT_TENANT, '昊食餐饮', 'ACTIVE', timestamp);
  db.prepare('INSERT INTO stores(id, tenant_id, name, status, business_hours, contact, pickup_note) VALUES (?, ?, ?, ?, ?, ?, ?)').run(DEFAULT_STORE, DEFAULT_TENANT, '昊食中心店', 'OPEN', JSON.stringify({ start: '06:00', end: '23:00' }), '021-88886666', '下单后请留意叫号');
  const permissions = {
    TENANT_ADMIN: ['STORE_MANAGE', 'USER_MANAGE', 'ROLE_MANAGE', 'DISH_MANAGE', 'WORKFLOW_MANAGE', 'ORDER_MANAGE', 'WORK_ORDER_HANDLE', 'AUDIT_VIEW', 'MONITOR_VIEW'],
    STORE_ADMIN: ['DISH_MANAGE', 'WORKFLOW_MANAGE', 'ORDER_MANAGE', 'WORK_ORDER_HANDLE', 'AUDIT_VIEW'],
    HANDLER: ['WORK_ORDER_HANDLE'],
    CUSTOMER: ['ORDER_CREATE', 'ORDER_VIEW_SELF']
  };
  const addRole = db.prepare('INSERT INTO roles(id, tenant_id, code, name, permissions, data_scope) VALUES (?, ?, ?, ?, ?, ?)');
  addRole.run('role-admin', DEFAULT_TENANT, 'TENANT_ADMIN', '租户管理员', JSON.stringify(permissions.TENANT_ADMIN), 'TENANT');
  addRole.run('role-store-admin', DEFAULT_TENANT, 'STORE_ADMIN', '店铺管理员', JSON.stringify(permissions.STORE_ADMIN), 'STORE');
  addRole.run('role-handler', DEFAULT_TENANT, 'HANDLER', '处理员', JSON.stringify(permissions.HANDLER), 'GROUP');
  addRole.run('role-customer', DEFAULT_TENANT, 'CUSTOMER', '顾客', JSON.stringify(permissions.CUSTOMER), 'SELF');
  const addUser = db.prepare('INSERT INTO users(id, tenant_id, account, mobile, name, password_hash, user_type, role_id, status, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)');
  addUser.run('admin-demo', DEFAULT_TENANT, 'admin', '13800000001', '系统管理员', hashPassword('admin123'), 'ADMIN', 'role-admin', 'ACTIVE', timestamp, timestamp);
  addUser.run('worker-a', DEFAULT_TENANT, 'xiaolin', '13800000002', '小林', hashPassword('demo123'), 'MERCHANT', 'role-store-admin', 'ACTIVE', timestamp, timestamp);
  addUser.run('worker-b', DEFAULT_TENANT, 'ajie', '13800000003', '阿杰', hashPassword('demo123'), 'MERCHANT', 'role-handler', 'ACTIVE', timestamp, timestamp);
  addUser.run('worker-c', DEFAULT_TENANT, 'zhoushifu', '13800000004', '周师傅', hashPassword('demo123'), 'MERCHANT', 'role-store-admin', 'ACTIVE', timestamp, timestamp);
  addUser.run('customer-demo', DEFAULT_TENANT, 'customer', '13800000000', '演示顾客', hashPassword('demo123'), 'CUSTOMER', 'role-customer', 'ACTIVE', timestamp, timestamp);
  const addUserStore = db.prepare('INSERT INTO user_stores(tenant_id, user_id, store_id) VALUES (?, ?, ?)');
  ['admin-demo', 'worker-a', 'worker-b', 'worker-c'].forEach((userId) => addUserStore.run(DEFAULT_TENANT, userId, DEFAULT_STORE));
  const addGroup = db.prepare('INSERT INTO handling_groups(id, tenant_id, store_id, name, terminal_types) VALUES (?, ?, ?, ?, ?)');
  addGroup.run('group-kitchen', DEFAULT_TENANT, DEFAULT_STORE, '后厨', JSON.stringify(['ANDROID_B', 'PC']));
  addGroup.run('group-drink', DEFAULT_TENANT, DEFAULT_STORE, '饮品台', JSON.stringify(['ANDROID_B', 'PC']));
  const addWorker = db.prepare('INSERT INTO workers(id, tenant_id, store_id, name, group_id, group_name, permissions, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?)');
  addWorker.run('worker-a', DEFAULT_TENANT, DEFAULT_STORE, '小林', 'group-kitchen', '后厨', JSON.stringify(['WORK_ORDER_HANDLE', 'DISH_MANAGE']), 'ACTIVE');
  addWorker.run('worker-b', DEFAULT_TENANT, DEFAULT_STORE, '阿杰', 'group-kitchen', '后厨', JSON.stringify(['WORK_ORDER_HANDLE']), 'ACTIVE');
  addWorker.run('worker-c', DEFAULT_TENANT, DEFAULT_STORE, '周师傅', 'group-drink', '饮品台', JSON.stringify(['WORK_ORDER_HANDLE', 'DISH_MANAGE']), 'ACTIVE');
  const categories = [['cat-hot', '热菜', 10], ['cat-stew', '炖菜', 20], ['cat-main', '主食', 30], ['cat-drink', '饮品', 40]];
  const addCategory = db.prepare('INSERT INTO dish_categories(id, tenant_id, name, sort_no, status) VALUES (?, ?, ?, ?, ?)');
  categories.forEach((category) => addCategory.run(category[0], DEFAULT_TENANT, category[1], category[2], 'ACTIVE'));
  const dishes = [
    ['cat-hot', '宫保鸡丁', '热菜', 3200, '鸡腿肉、花生与干辣椒，咸鲜微辣。', 'https://images.unsplash.com/photo-1603133872878-684f208fb84b?auto=format&fit=crop&w=900&q=80', [['准备食材', '鸡腿肉切丁并用盐、淀粉和料酒抓匀。', 5], ['滑炒鸡丁', '热锅下油，将鸡丁快速滑炒至表面变白。', 4], ['合炒收汁', '加入辣椒、花生和调味汁，大火翻炒收汁。', 3]]],
    ['cat-stew', '番茄牛腩', '炖菜', 4600, '慢炖牛腩配酸甜番茄汤汁。', 'https://images.unsplash.com/photo-1547592180-85f173990554?auto=format&fit=crop&w=900&q=80', [['牛腩预处理', '牛腩焯水洗净，番茄切块备用。', 8], ['炒制底料', '炒香葱姜与一半番茄，炒至出汁。', 5], ['炖煮装盘', '加入牛腩和高汤炖至软烂。', 40]]],
    ['cat-main', '葱油拌面', '主食', 1800, '现熬葱油与细面，香气清爽。', 'https://images.unsplash.com/photo-1563379926898-05f4575a45d8?auto=format&fit=crop&w=900&q=80', [['煮面', '水沸后下面，煮至面条中心无硬芯。', 4], ['调制葱油', '碗中加入葱油、生抽和少量糖拌匀。', 2], ['拌面出餐', '面条沥水后趁热拌匀。', 1]]],
    ['cat-drink', '鲜柠气泡水', '饮品', 1200, '鲜柠檬与冰爽气泡水。', 'https://images.unsplash.com/photo-1513558161293-cdaf765ed2fd?auto=format&fit=crop&w=900&q=80', [['切配柠檬', '柠檬洗净后切片。', 2], ['调制饮品', '加入糖浆、冰块与气泡水。', 1]]]
  ];
  const addDish = db.prepare('INSERT INTO dishes(tenant_id, category_id, name, category, price, description, image, status, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)');
  for (const dish of dishes) {
    const result = addDish.run(DEFAULT_TENANT, dish[0], dish[1], dish[2], dish[3], dish[4], dish[5], 'ON_SALE', timestamp);
    addRecipeVersion(db, DEFAULT_TENANT, Number(result.lastInsertRowid), dish[6].map((step) => ({ title: step[0], instruction: step[1], durationMin: step[2] })));
    db.prepare('INSERT INTO store_dishes(tenant_id, store_id, dish_id, price_override, sale_status) VALUES (?, ?, ?, NULL, ?)').run(DEFAULT_TENANT, DEFAULT_STORE, result.lastInsertRowid, 'ON_SALE');
  }
  const addWorkflow = db.prepare('INSERT INTO workflows(tenant_id, store_id, name, category_id, priority, group_id, active, version_no, is_default, updated_at) VALUES (?, ?, ?, ?, ?, ?, 1, 1, ?, ?)');
  const kitchen = addWorkflow.run(DEFAULT_TENANT, DEFAULT_STORE, '后厨分类路由', null, 10, 'group-kitchen', 1, timestamp);
  const drink = addWorkflow.run(DEFAULT_TENANT, DEFAULT_STORE, '饮品专用路由', 'cat-drink', 100, 'group-drink', 0, timestamp);
  const addCandidate = db.prepare('INSERT INTO workflow_candidates(workflow_id, worker_id) VALUES (?, ?)');
  addCandidate.run(kitchen.lastInsertRowid, 'worker-a');
  addCandidate.run(kitchen.lastInsertRowid, 'worker-b');
  addCandidate.run(drink.lastInsertRowid, 'worker-c');
}

function initialize(db) {
  migrateLegacySchema(db);
  createSchema(db);
  seed(db);
}

function publicUser(db, user) {
  const role = db.prepare('SELECT code, name, permissions, data_scope FROM roles WHERE id = ?').get(user.role_id);
  const storeIds = db.prepare('SELECT store_id FROM user_stores WHERE user_id = ?').all(user.id).map((item) => item.store_id);
  return {
    id: user.id, tenantId: user.tenant_id, account: user.account, mobile: user.mobile, name: user.name,
    userType: user.user_type, status: user.status, roleCode: role?.code, roleName: role?.name,
    permissions: parseJson(role?.permissions, []), dataScope: role?.data_scope, storeIds
  };
}

function requestContext(db, req, url) {
  const authorization = String(req.headers.authorization || '');
  const token = authorization.startsWith('Bearer ') ? authorization.slice(7) : url.searchParams.get('access_token');
  if (token) {
    const session = db.prepare(`
      SELECT s.id AS session_id, u.* FROM sessions s JOIN users u ON u.id = s.user_id
      WHERE s.access_token_hash = ? AND s.revoked_at IS NULL AND s.access_expires_at > ? AND u.status = 'ACTIVE'
    `).get(hashToken(token), now());
    if (session) {
      db.prepare('UPDATE sessions SET last_seen_at = ? WHERE id = ?').run(now(), session.session_id);
      const user = publicUser(db, session);
      const selectedStore = req.headers['x-store-id'] || url.searchParams.get('storeId') || user.storeIds[0] || DEFAULT_STORE;
      const requestedStore = user.dataScope === 'TENANT' || user.userType === 'CUSTOMER' || user.storeIds.includes(selectedStore) ? selectedStore : user.storeIds[0];
      return { tenantId: user.tenantId, userId: user.id, storeId: requestedStore, ip: req.socket.remoteAddress || '', authenticated: true, sessionId: session.session_id, user };
    }
  }
  return {
    tenantId: req.headers['x-tenant-id'] || DEFAULT_TENANT,
    userId: req.headers['x-user-id'] || url.searchParams.get('customerId') || null,
    storeId: req.headers['x-store-id'] || url.searchParams.get('storeId') || DEFAULT_STORE,
    ip: req.socket.remoteAddress || '', authenticated: false, sessionId: null, user: null
  };
}

function issueSession(db, user, req, device = '') {
  const accessToken = createToken();
  const refreshToken = createToken();
  const timestamp = new Date();
  const accessExpiresAt = new Date(timestamp.getTime() + 30 * 60 * 1000).toISOString();
  const refreshExpiresAt = new Date(timestamp.getTime() + 30 * 24 * 60 * 60 * 1000).toISOString();
  const sessionId = randomUUID();
  db.prepare('INSERT INTO sessions(id, tenant_id, user_id, access_token_hash, refresh_token_hash, access_expires_at, refresh_expires_at, device, ip, created_at, last_seen_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)').run(sessionId, user.tenant_id, user.id, hashToken(accessToken), hashToken(refreshToken), accessExpiresAt, refreshExpiresAt, device, req.socket.remoteAddress || '', now(), now());
  return { accessToken, refreshToken, accessExpiresAt, refreshExpiresAt, user: publicUser(db, user) };
}

function hasPermission(context, permission) {
  return Boolean(context.user?.permissions.includes(permission));
}

function latestRecipe(db, dishId) {
  const version = db.prepare("SELECT * FROM recipe_versions WHERE dish_id = ? AND status = 'PUBLISHED' ORDER BY version_no DESC LIMIT 1").get(dishId);
  if (!version) return { versionNo: 0, steps: [] };
  return {
    versionNo: version.version_no,
    steps: db.prepare('SELECT id, step_no AS stepNo, title, instruction, duration_min AS durationMin, media_url AS mediaUrl FROM recipe_steps WHERE recipe_version_id = ? ORDER BY step_no').all(version.id)
  };
}

function listDishes(db, tenantId = DEFAULT_TENANT, storeId = DEFAULT_STORE, includeOffSale = true) {
  const rows = db.prepare(`
    SELECT d.*, sd.price_override, sd.sale_status
    FROM dishes d LEFT JOIN store_dishes sd ON sd.dish_id = d.id AND sd.store_id = ?
    WHERE d.tenant_id = ? ${includeOffSale ? '' : "AND d.status = 'ON_SALE' AND sd.sale_status = 'ON_SALE'"}
    ORDER BY d.id
  `).all(storeId, tenantId);
  return rows.map((dish) => {
    const recipe = latestRecipe(db, dish.id);
    return { ...dish, price: dish.price_override ?? dish.price, status: dish.sale_status === 'SOLD_OUT' ? 'SOLD_OUT' : dish.status, recipeVersion: recipe.versionNo, steps: recipe.steps };
  });
}

function listWorkflows(db, tenantId = DEFAULT_TENANT, storeId = DEFAULT_STORE) {
  return db.prepare('SELECT * FROM workflows WHERE tenant_id = ? AND store_id = ? ORDER BY priority DESC, id').all(tenantId, storeId).map((workflow) => ({
    ...workflow,
    active: Boolean(workflow.active),
    isDefault: Boolean(workflow.is_default),
    candidateIds: db.prepare('SELECT worker_id FROM workflow_candidates WHERE workflow_id = ? ORDER BY worker_id').all(workflow.id).map((row) => row.worker_id)
  }));
}

function getOrderItems(db, orderId) {
  return db.prepare('SELECT * FROM order_items WHERE order_id = ? ORDER BY id').all(orderId).map((item) => ({
    ...item,
    snapshot: parseJson(item.snapshot_json, {}),
    recipe: parseJson(item.recipe_snapshot, [])
  }));
}

function getHistory(db, orderId) {
  return db.prepare('SELECT from_status AS fromStatus, to_status AS toStatus, operator_id AS operatorId, reason, created_at AS createdAt FROM order_status_history WHERE order_id = ? ORDER BY id').all(orderId);
}

function decorateOrder(db, order) {
  return {
    ...order,
    items: getOrderItems(db, order.id),
    timeline: getHistory(db, order.id),
    routes: db.prepare('SELECT workflow_id AS workflowId, workflow_version AS workflowVersion, rule_name AS ruleName, target_json AS targetJson, reason_json AS reasonJson, created_at AS createdAt FROM route_records WHERE order_id = ? ORDER BY id').all(order.id).map((route) => ({ ...route, targets: parseJson(route.targetJson, []), reason: parseJson(route.reasonJson, {}) }))
  };
}

function listOrders(db, tenantId, customerId = null, storeId = null) {
  let rows;
  if (customerId) rows = db.prepare('SELECT * FROM orders WHERE tenant_id = ? AND customer_id = ? ORDER BY created_at DESC').all(tenantId, customerId);
  else if (storeId) rows = db.prepare('SELECT * FROM orders WHERE tenant_id = ? AND store_id = ? ORDER BY created_at DESC').all(tenantId, storeId);
  else rows = db.prepare('SELECT * FROM orders WHERE tenant_id = ? ORDER BY created_at DESC').all(tenantId);
  return rows.map((order) => decorateOrder(db, order));
}

function getWorkOrder(db, tenantId, workOrderId) {
  const row = db.prepare(`
    SELECT wo.*, o.order_no, o.customer_name, o.note, o.total_amount, o.created_at AS order_created_at
    FROM work_orders wo JOIN orders o ON o.id = wo.order_id
    WHERE wo.id = ? AND wo.tenant_id = ?
  `).get(workOrderId, tenantId);
  if (!row) return null;
  const items = db.prepare(`
    SELECT oi.* FROM work_order_items wi JOIN order_items oi ON oi.id = wi.order_item_id
    WHERE wi.work_order_id = ? ORDER BY oi.id
  `).all(workOrderId).map((item) => ({ ...item, snapshot: parseJson(item.snapshot_json, {}), recipe: parseJson(item.recipe_snapshot, []) }));
  return {
    ...row,
    candidates: db.prepare('SELECT w.id, w.name, w.group_name FROM work_order_candidates c JOIN workers w ON w.id = c.worker_id WHERE c.work_order_id = ? ORDER BY w.name').all(workOrderId),
    items
  };
}

function listWorkOrders(db, tenantId, workerId, status = null, storeId = null) {
  const params = [tenantId, workerId, workerId];
  let filter = '';
  if (status) {
    filter += ' AND wo.status = ?';
    params.push(status);
  }
  if (storeId) {
    filter += ' AND wo.store_id = ?';
    params.push(storeId);
  }
  const rows = db.prepare(`
    SELECT DISTINCT wo.id FROM work_orders wo
    JOIN work_order_candidates c ON c.work_order_id = wo.id
    WHERE wo.tenant_id = ? AND c.worker_id = ? AND (wo.status = 'PENDING' OR wo.assignee_id = ?) ${filter}
    ORDER BY wo.created_at DESC
  `).all(...params);
  return rows.map((row) => getWorkOrder(db, tenantId, row.id));
}

function recordHistory(db, tenantId, orderId, fromStatus, toStatus, operatorId = null, reason = '') {
  db.prepare('INSERT INTO order_status_history(tenant_id, order_id, from_status, to_status, operator_id, reason, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)').run(tenantId, orderId, fromStatus, toStatus, operatorId, reason, now());
}

function addOutbox(db, tenantId, aggregateId, eventType, payload) {
  const result = db.prepare('INSERT INTO outbox_events(tenant_id, aggregate_id, event_type, payload, status, created_at) VALUES (?, ?, ?, ?, ?, ?)').run(tenantId, aggregateId, eventType, JSON.stringify(payload), 'PENDING', now());
  return Number(result.lastInsertRowid);
}

function addAudit(db, context, action, targetType, targetId, before = null, after = null) {
  db.prepare('INSERT INTO audit_logs(tenant_id, operator_id, action, target_type, target_id, before_json, after_json, ip, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)').run(context.tenantId, context.userId, action, targetType, String(targetId), before && JSON.stringify(before), after && JSON.stringify(after), context.ip, now());
}

function changeOrderStatus(db, tenantId, orderId, nextStatus, operatorId = null, reason = '') {
  const order = db.prepare('SELECT status FROM orders WHERE id = ? AND tenant_id = ?').get(orderId, tenantId);
  if (!order || order.status === nextStatus) return;
  db.prepare('UPDATE orders SET status = ?, updated_at = ? WHERE id = ? AND tenant_id = ?').run(nextStatus, now(), orderId, tenantId);
  recordHistory(db, tenantId, orderId, order.status, nextStatus, operatorId, reason);
}

function aggregateOrder(db, tenantId, orderId, operatorId = null) {
  const workOrders = db.prepare('SELECT status, required FROM work_orders WHERE order_id = ? AND tenant_id = ?').all(orderId, tenantId);
  if (!workOrders.length) return changeOrderStatus(db, tenantId, orderId, 'ROUTING_FAILED', operatorId, '没有生成工单');
  let next = 'PENDING_ACCEPTANCE';
  if (workOrders.some((item) => item.status === 'EXCEPTION' || item.status === 'CANCELED' && item.required)) next = 'EXCEPTION';
  else if (workOrders.filter((item) => item.required).every((item) => item.status === 'COMPLETED')) next = 'COMPLETED';
  else if (workOrders.some((item) => ['PROCESSING', 'COMPLETED'].includes(item.status))) next = 'PROCESSING';
  changeOrderStatus(db, tenantId, orderId, next, operatorId);
}

function makeOrderNo(db) {
  const date = new Date();
  const day = [date.getUTCFullYear(), String(date.getUTCMonth() + 1).padStart(2, '0'), String(date.getUTCDate()).padStart(2, '0')].join('');
  const count = db.prepare('SELECT COUNT(*) AS total FROM orders WHERE order_no LIKE ?').get(`HS${day}%`).total;
  return `HS${day}${String(count + 1).padStart(4, '0')}`;
}

function selectWorkflow(db, tenantId, storeId, categoryId) {
  return db.prepare(`
    SELECT * FROM workflows WHERE tenant_id = ? AND store_id = ? AND active = 1
      AND (category_id = ? OR is_default = 1)
    ORDER BY CASE WHEN category_id = ? THEN 0 ELSE 1 END, priority DESC, id LIMIT 1
  `).get(tenantId, storeId, categoryId, categoryId);
}

function serveStatic(req, res, publicDir) {
  const requestPath = decodeURIComponent(new URL(req.url, 'http://localhost').pathname);
  const relative = requestPath === '/' ? 'index.html' : requestPath.slice(1);
  const filePath = resolve(publicDir, relative);
  if (!filePath.startsWith(resolve(publicDir)) || !existsSync(filePath)) return false;
  const types = { '.html': 'text/html; charset=utf-8', '.css': 'text/css; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.png': 'image/png', '.webp': 'image/webp' };
  res.writeHead(200, { 'Content-Type': types[extname(filePath)] || 'application/octet-stream', 'Cache-Control': 'no-cache' });
  res.end(readFileSync(filePath));
  return true;
}

export function createMealServer(options = {}) {
  const dbPath = options.dbPath || join(projectRoot, 'data', 'meal.db');
  const publicDir = options.publicDir || join(projectRoot, 'public');
  if (dbPath !== ':memory:') mkdirSync(dirname(dbPath), { recursive: true });
  const db = new DatabaseSync(dbPath);
  const allowLegacyAuth = options.allowLegacyAuth === true;
  initialize(db);
  const streams = new Set();

  function broadcast(type, payload) {
    const message = `event: ${type}\ndata: ${JSON.stringify(payload)}\n\n`;
    for (const stream of streams) stream.write(message);
  }

  function emitBusinessEvent(tenantId, aggregateId, type, payload) {
    const eventId = addOutbox(db, tenantId, aggregateId, type, payload);
    broadcast(type.toLowerCase().replaceAll('_', '-'), { eventId, ...payload });
  }

  function publishOutboxBatch() {
    const events = db.prepare("SELECT * FROM outbox_events WHERE status IN ('PENDING', 'RETRY') AND (next_retry_at IS NULL OR next_retry_at <= ?) ORDER BY id LIMIT 50").all(now());
    for (const event of events) {
      const payload = parseJson(event.payload, {});
      try {
        const receivers = payload.candidateIds?.length ? payload.candidateIds : [payload.customerId || payload.orderId || null];
        const insertLog = db.prepare('INSERT INTO notification_logs(tenant_id, event_id, channel, receiver_id, status, error_message, retry_count, created_at, updated_at) VALUES (?, ?, ?, ?, ?, NULL, ?, ?, ?)');
        receivers.forEach((receiverId) => insertLog.run(event.tenant_id, event.id, 'SSE', receiverId, 'SENT', event.retry_count, now(), now()));
        db.prepare("UPDATE outbox_events SET status = 'PUBLISHED', published_at = ? WHERE id = ?").run(now(), event.id);
        broadcast(event.event_type.toLowerCase().replaceAll('_', '-'), { eventId: event.id, ...payload });
      } catch (error) {
        const retryCount = event.retry_count + 1;
        const delaySeconds = Math.min(300, 2 ** retryCount);
        const nextRetryAt = new Date(Date.now() + delaySeconds * 1000).toISOString();
        db.prepare("UPDATE outbox_events SET status = ?, retry_count = ?, next_retry_at = ? WHERE id = ?").run(retryCount >= 8 ? 'DEAD' : 'RETRY', retryCount, nextRetryAt, event.id);
        db.prepare('INSERT INTO notification_logs(tenant_id, event_id, channel, receiver_id, status, error_message, retry_count, created_at, updated_at) VALUES (?, ?, ?, NULL, ?, ?, ?, ?, ?)').run(event.tenant_id, event.id, 'SSE', 'FAILED', error.message, retryCount, now(), now());
      }
    }
  }

  const outboxTimer = setInterval(publishOutboxBatch, 500);
  outboxTimer.unref();

  const server = createServer(async (req, res) => {
    const url = new URL(req.url, 'http://localhost');
    const path = url.pathname;
    const context = requestContext(db, req, url);
    try {
      if (req.method === 'POST' && path === '/api/auth/login') {
        const body = await readJson(req);
        const user = db.prepare("SELECT * FROM users WHERE account = ? AND status = 'ACTIVE' ORDER BY tenant_id LIMIT 1").get(body.account?.trim());
        if (!user || !verifyPassword(body.password || '', user.password_hash)) return json(res, 401, { code: 'INVALID_CREDENTIALS', message: '账号或密码错误' });
        const session = issueSession(db, user, req, body.device?.trim() || 'Web');
        addAudit(db, { tenantId: user.tenant_id, userId: user.id, ip: context.ip }, 'LOGIN', 'SESSION', session.accessToken.slice(0, 8));
        return json(res, 200, session);
      }

      if (req.method === 'POST' && path === '/api/auth/refresh') {
        const body = await readJson(req);
        const session = db.prepare('SELECT * FROM sessions WHERE refresh_token_hash = ? AND revoked_at IS NULL AND refresh_expires_at > ?').get(hashToken(body.refreshToken || ''), now());
        if (!session) return json(res, 401, { code: 'INVALID_REFRESH_TOKEN', message: '登录已过期，请重新登录' });
        const user = db.prepare("SELECT * FROM users WHERE id = ? AND status = 'ACTIVE'").get(session.user_id);
        if (!user) return json(res, 401, { code: 'USER_DISABLED', message: '用户已停用' });
        db.prepare('UPDATE sessions SET revoked_at = ? WHERE id = ?').run(now(), session.id);
        return json(res, 200, issueSession(db, user, req, session.device));
      }

      if (req.method === 'POST' && path === '/api/auth/logout') {
        if (context.sessionId) db.prepare('UPDATE sessions SET revoked_at = ? WHERE id = ?').run(now(), context.sessionId);
        res.writeHead(204);
        return res.end();
      }

      if (req.method === 'GET' && path === '/api/auth/me') {
        return context.authenticated ? json(res, 200, context.user) : json(res, 401, { code: 'UNAUTHORIZED', message: '请先登录' });
      }

      if (req.method === 'GET' && path === '/api/events') {
        if (!context.authenticated) return json(res, 401, { code: 'UNAUTHORIZED', message: '请先登录' });
        res.writeHead(200, { 'Content-Type': 'text/event-stream; charset=utf-8', 'Cache-Control': 'no-cache', Connection: 'keep-alive' });
        res.write('event: connected\ndata: {}\n\n');
        streams.add(res);
        req.on('close', () => streams.delete(res));
        return;
      }

      if (!context.authenticated && !allowLegacyAuth && (path === '/api/bootstrap' || path.startsWith('/api/c/') || path.startsWith('/api/b/') || path.startsWith('/api/admin/'))) {
        return json(res, 401, { code: 'UNAUTHORIZED', message: '请先登录' });
      }
      if (context.authenticated && path.startsWith('/api/c/') && !hasPermission(context, 'ORDER_CREATE')) {
        return json(res, 403, { code: 'FORBIDDEN', message: '当前账号不能使用顾客端接口' });
      }
      if (context.authenticated && path.startsWith('/api/b/') && context.user.userType !== 'MERCHANT') {
        return json(res, 403, { code: 'FORBIDDEN', message: '当前账号不能使用商家端接口' });
      }

      if (req.method === 'GET' && path === '/api/bootstrap') {
        const customerId = context.user?.userType === 'CUSTOMER' ? context.userId : null;
        const customerView = Boolean(customerId);
        return json(res, 200, {
          tenant: db.prepare('SELECT * FROM tenants WHERE id = ?').get(context.tenantId),
          stores: db.prepare('SELECT * FROM stores WHERE tenant_id = ? ORDER BY name').all(context.tenantId),
          categories: db.prepare('SELECT * FROM dish_categories WHERE tenant_id = ? ORDER BY sort_no').all(context.tenantId),
          dishes: listDishes(db, context.tenantId, context.storeId, !customerView),
          workers: customerView ? [] : db.prepare('SELECT * FROM workers WHERE tenant_id = ? ORDER BY name').all(context.tenantId).map((worker) => ({ ...worker, permissions: parseJson(worker.permissions, []) })),
          workflows: customerView ? [] : listWorkflows(db, context.tenantId, context.storeId),
          orders: listOrders(db, context.tenantId, customerId, customerView ? null : context.storeId)
        });
      }

      if (req.method === 'GET' && (path === '/api/dishes' || path === `/api/c/stores/${context.storeId}/menu`)) return json(res, 200, listDishes(db, context.tenantId, context.storeId, path === '/api/dishes'));
      if (req.method === 'GET' && path === '/api/c/stores') return json(res, 200, db.prepare("SELECT * FROM stores WHERE tenant_id = ? AND status = 'OPEN' ORDER BY name").all(context.tenantId));
      if (req.method === 'GET' && path === '/api/admin/orders' && !hasPermission(context, 'ORDER_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有订单管理权限' });
      if (req.method === 'GET' && (path === '/api/orders' || path === '/api/c/orders' || path === '/api/admin/orders')) return json(res, 200, listOrders(db, context.tenantId, url.searchParams.get('customerId') || (path === '/api/c/orders' ? context.userId : null), path === '/api/admin/orders' ? context.storeId : null));
      if (req.method === 'GET' && (path === '/api/work-orders' || path === '/api/b/work-orders')) return json(res, 200, listWorkOrders(db, context.tenantId, url.searchParams.get('workerId') || context.userId, url.searchParams.get('status'), context.storeId));

      const orderDetailMatch = path.match(/^\/api\/c\/orders\/([^/]+)$/);
      if (req.method === 'GET' && orderDetailMatch) {
        const order = db.prepare('SELECT * FROM orders WHERE id = ? AND tenant_id = ? AND customer_id = ?').get(orderDetailMatch[1], context.tenantId, context.userId);
        return order ? json(res, 200, decorateOrder(db, order)) : json(res, 404, { code: 'NOT_FOUND', message: '订单不存在' });
      }

      const workDetailMatch = path.match(/^\/api\/b\/work-orders\/([^/]+)$/);
      if (req.method === 'GET' && workDetailMatch) {
        const candidate = db.prepare('SELECT 1 FROM work_order_candidates WHERE work_order_id = ? AND worker_id = ? AND tenant_id = ?').get(workDetailMatch[1], context.userId, context.tenantId);
        const workOrder = candidate ? getWorkOrder(db, context.tenantId, workDetailMatch[1]) : null;
        return workOrder ? json(res, 200, workOrder) : json(res, 404, { code: 'NOT_FOUND', message: '工单不存在或无权访问' });
      }

      if (req.method === 'GET' && path === '/api/b/sync') {
        const cursor = Math.max(0, Number(url.searchParams.get('cursor')) || 0);
        const events = db.prepare('SELECT * FROM outbox_events WHERE tenant_id = ? AND id > ? ORDER BY id LIMIT 100').all(context.tenantId, cursor).map((event) => ({ ...event, payload: parseJson(event.payload, {}) }));
        return json(res, 200, { cursor: events.at(-1)?.id || cursor, events, workOrders: listWorkOrders(db, context.tenantId, context.userId, null, context.storeId) });
      }

      if (req.method === 'POST' && (path === '/api/dishes' || path === '/api/b/dishes' || path === '/api/admin/dishes')) {
        if (path !== '/api/dishes' && (!context.authenticated || !hasPermission(context, 'DISH_MANAGE'))) return json(res, 403, { code: 'FORBIDDEN', message: '没有菜品管理权限' });
        const body = await readJson(req);
        const steps = Array.isArray(body.steps) ? body.steps.filter((step) => step.title?.trim() && step.instruction?.trim()) : [];
        if (!body.name?.trim() || !body.category?.trim() || !Number.isInteger(body.price) || body.price < 0 || !steps.length) return json(res, 400, { code: 'INVALID_DISH', message: '请填写菜品、分类、价格和制作步骤' });
        const category = db.prepare('SELECT * FROM dish_categories WHERE tenant_id = ? AND (id = ? OR name = ?)').get(context.tenantId, body.categoryId || '', body.category.trim());
        if (!category) return json(res, 400, { code: 'INVALID_CATEGORY', message: '菜品分类不存在' });
        db.exec('BEGIN');
        try {
          const result = db.prepare('INSERT INTO dishes(tenant_id, category_id, name, category, price, description, image, status, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)').run(context.tenantId, category.id, body.name.trim(), category.name, body.price, body.description?.trim() || '', body.image?.trim() || '', 'ON_SALE', now());
          addRecipeVersion(db, context.tenantId, Number(result.lastInsertRowid), steps);
          db.prepare('INSERT INTO store_dishes(tenant_id, store_id, dish_id, price_override, sale_status) VALUES (?, ?, ?, NULL, ?)').run(context.tenantId, context.storeId, result.lastInsertRowid, 'ON_SALE');
          addAudit(db, context, 'DISH_CREATE', 'DISH', result.lastInsertRowid, null, body);
          db.exec('COMMIT');
          const dish = listDishes(db, context.tenantId, context.storeId).find((item) => item.id === Number(result.lastInsertRowid));
          emitBusinessEvent(context.tenantId, String(dish.id), 'CATALOG_CHANGED', { dishId: dish.id });
          return json(res, 201, dish);
        } catch (error) {
          db.exec('ROLLBACK');
          throw error;
        }
      }

      const dishMatch = path.match(/^\/api\/(?:dishes|b\/dishes|admin\/dishes)\/(\d+)$/);
      if (req.method === 'PUT' && dishMatch) {
        if (!path.startsWith('/api/dishes/') && (!context.authenticated || !hasPermission(context, 'DISH_MANAGE'))) return json(res, 403, { code: 'FORBIDDEN', message: '没有菜品管理权限' });
        const dishId = Number(dishMatch[1]);
        const body = await readJson(req);
        const before = listDishes(db, context.tenantId, context.storeId).find((item) => item.id === dishId);
        const steps = Array.isArray(body.steps) ? body.steps.filter((step) => step.title?.trim() && step.instruction?.trim()) : [];
        if (!before) return json(res, 404, { code: 'NOT_FOUND', message: '菜品不存在' });
        if (!body.name?.trim() || !steps.length) return json(res, 400, { code: 'INVALID_DISH', message: '菜品名称和制作步骤不能为空' });
        db.exec('BEGIN');
        try {
          db.prepare('UPDATE dishes SET name = ?, category = ?, price = ?, description = ?, image = ?, status = ?, updated_at = ? WHERE id = ? AND tenant_id = ?').run(body.name.trim(), body.category?.trim() || before.category, Number(body.price), body.description?.trim() || '', body.image?.trim() || '', body.status || 'ON_SALE', now(), dishId, context.tenantId);
          addRecipeVersion(db, context.tenantId, dishId, steps);
          addAudit(db, context, 'DISH_UPDATE_PUBLISH', 'DISH', dishId, before, body);
          db.exec('COMMIT');
          const dish = listDishes(db, context.tenantId, context.storeId).find((item) => item.id === dishId);
          emitBusinessEvent(context.tenantId, String(dishId), 'CATALOG_CHANGED', { dishId });
          return json(res, 200, dish);
        } catch (error) {
          db.exec('ROLLBACK');
          throw error;
        }
      }

      const saleMatch = path.match(/^\/api\/b\/dishes\/(\d+)\/sale-status$/);
      if (req.method === 'POST' && saleMatch) {
        if (!context.authenticated || !hasPermission(context, 'DISH_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有菜品管理权限' });
        const body = await readJson(req);
        if (!['ON_SALE', 'OFF_SALE', 'SOLD_OUT'].includes(body.status)) return json(res, 400, { code: 'INVALID_STATUS', message: '售卖状态无效' });
        const result = db.prepare('UPDATE store_dishes SET sale_status = ? WHERE tenant_id = ? AND store_id = ? AND dish_id = ?').run(body.status, context.tenantId, context.storeId, Number(saleMatch[1]));
        if (!result.changes) return json(res, 404, { code: 'NOT_FOUND', message: '门店菜品不存在' });
        addAudit(db, context, 'DISH_SALE_STATUS', 'DISH', saleMatch[1], null, body);
        emitBusinessEvent(context.tenantId, saleMatch[1], 'CATALOG_CHANGED', { dishId: Number(saleMatch[1]) });
        return json(res, 200, { status: body.status });
      }

      const recipeDraftMatch = path.match(/^\/api\/(?:b|admin)\/dishes\/(\d+)\/recipe-draft$/);
      if (recipeDraftMatch && ['GET', 'PUT'].includes(req.method)) {
        if (!context.authenticated || !hasPermission(context, 'DISH_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有菜品管理权限' });
        const dishId = Number(recipeDraftMatch[1]);
        const dish = db.prepare('SELECT id FROM dishes WHERE id = ? AND tenant_id = ?').get(dishId, context.tenantId);
        if (!dish) return json(res, 404, { code: 'NOT_FOUND', message: '菜品不存在' });
        if (req.method === 'GET') {
          const draft = db.prepare('SELECT * FROM recipe_drafts WHERE tenant_id = ? AND dish_id = ?').get(context.tenantId, dishId);
          return json(res, 200, draft ? { steps: parseJson(draft.steps_json, []), updatedBy: draft.updated_by, updatedAt: draft.updated_at } : { steps: latestRecipe(db, dishId).steps });
        }
        const body = await readJson(req);
        const steps = Array.isArray(body.steps) ? body.steps.filter((step) => step.title?.trim() && step.instruction?.trim()) : [];
        if (!steps.length) return json(res, 400, { code: 'RECIPE_REQUIRED', message: '至少需要一个制作步骤' });
        db.prepare(`INSERT INTO recipe_drafts(tenant_id, dish_id, steps_json, updated_by, updated_at) VALUES (?, ?, ?, ?, ?)
          ON CONFLICT(tenant_id, dish_id) DO UPDATE SET steps_json = excluded.steps_json, updated_by = excluded.updated_by, updated_at = excluded.updated_at`).run(context.tenantId, dishId, JSON.stringify(steps), context.userId, now());
        addAudit(db, context, 'RECIPE_DRAFT_SAVE', 'DISH', dishId, null, { stepCount: steps.length });
        return json(res, 200, { dishId, steps, updatedAt: now() });
      }

      const recipePublishMatch = path.match(/^\/api\/(?:b|admin)\/dishes\/(\d+)\/recipe-publish$/);
      if (req.method === 'POST' && recipePublishMatch) {
        if (!context.authenticated || !hasPermission(context, 'DISH_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有菜品管理权限' });
        const dishId = Number(recipePublishMatch[1]);
        const draft = db.prepare('SELECT * FROM recipe_drafts WHERE tenant_id = ? AND dish_id = ?').get(context.tenantId, dishId);
        if (!draft) return json(res, 409, { code: 'NO_DRAFT', message: '没有待发布的制作步骤草稿' });
        db.exec('BEGIN');
        try {
          const version = addRecipeVersion(db, context.tenantId, dishId, parseJson(draft.steps_json, []));
          db.prepare('DELETE FROM recipe_drafts WHERE tenant_id = ? AND dish_id = ?').run(context.tenantId, dishId);
          addAudit(db, context, 'RECIPE_PUBLISH', 'DISH', dishId, null, version);
          addOutbox(db, context.tenantId, String(dishId), 'RECIPE_PUBLISHED', { dishId, versionNo: version.versionNo });
          db.exec('COMMIT');
          broadcast('catalog-changed', { dishId });
          return json(res, 200, { dishId, ...version, steps: latestRecipe(db, dishId).steps });
        } catch (error) {
          db.exec('ROLLBACK');
          throw error;
        }
      }

      const workflowUpdate = path.match(/^\/api\/(?:workflows|admin\/workflows)\/(\d+)$/);
      if (req.method === 'POST' && path === '/api/admin/workflows') {
        if (!context.authenticated || !hasPermission(context, 'WORKFLOW_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有工作流管理权限' });
        const body = await readJson(req);
        const group = db.prepare('SELECT * FROM handling_groups WHERE id = ? AND tenant_id = ? AND store_id = ?').get(body.groupId, context.tenantId, body.storeId || context.storeId);
        const validWorkers = new Set(db.prepare('SELECT id FROM workers WHERE tenant_id = ? AND store_id = ?').all(context.tenantId, body.storeId || context.storeId).map((item) => item.id));
        const candidateIds = [...new Set(body.candidateIds || [])].filter((id) => validWorkers.has(id));
        if (!body.name?.trim() || !group || !candidateIds.length) return json(res, 400, { code: 'INVALID_WORKFLOW', message: '流程名称、处理组和候选人不能为空' });
        db.exec('BEGIN');
        try {
          const result = db.prepare('INSERT INTO workflows(tenant_id, store_id, name, category_id, priority, group_id, active, version_no, is_default, updated_at) VALUES (?, ?, ?, ?, ?, ?, 1, 1, ?, ?)').run(context.tenantId, body.storeId || context.storeId, body.name.trim(), body.categoryId || null, Number(body.priority) || 0, group.id, body.isDefault ? 1 : 0, now());
          const workflowId = Number(result.lastInsertRowid);
          const insert = db.prepare('INSERT INTO workflow_candidates(workflow_id, worker_id) VALUES (?, ?)');
          candidateIds.forEach((id) => insert.run(workflowId, id));
          addAudit(db, context, 'WORKFLOW_CREATE_PUBLISH', 'WORKFLOW', workflowId, null, body);
          addOutbox(db, context.tenantId, String(workflowId), 'WORKFLOW_PUBLISHED', { workflowId, version: 1 });
          db.exec('COMMIT');
          return json(res, 201, listWorkflows(db, context.tenantId, body.storeId || context.storeId).find((item) => item.id === workflowId));
        } catch (error) {
          db.exec('ROLLBACK');
          throw error;
        }
      }

      if (req.method === 'PUT' && workflowUpdate) {
        if (path.startsWith('/api/admin/') && (!context.authenticated || !hasPermission(context, 'WORKFLOW_MANAGE'))) return json(res, 403, { code: 'FORBIDDEN', message: '没有工作流管理权限' });
        const workflowId = Number(workflowUpdate[1]);
        const body = await readJson(req);
        const validWorkers = new Set(db.prepare('SELECT id FROM workers WHERE tenant_id = ? AND store_id = ?').all(context.tenantId, context.storeId).map((item) => item.id));
        const candidateIds = [...new Set(body.candidateIds || [])].filter((id) => validWorkers.has(id));
        if (!candidateIds.length) return json(res, 400, { code: 'CANDIDATE_REQUIRED', message: '至少选择一个候选处理人' });
        const before = db.prepare('SELECT * FROM workflows WHERE id = ? AND tenant_id = ?').get(workflowId, context.tenantId);
        if (!before) return json(res, 404, { code: 'NOT_FOUND', message: '工作流不存在' });
        db.exec('BEGIN');
        try {
          db.prepare('UPDATE workflows SET name = ?, active = 1, version_no = version_no + 1, updated_at = ? WHERE id = ? AND tenant_id = ?').run(body.name?.trim() || before.name, now(), workflowId, context.tenantId);
          db.prepare('DELETE FROM workflow_candidates WHERE workflow_id = ?').run(workflowId);
          const insert = db.prepare('INSERT INTO workflow_candidates(workflow_id, worker_id) VALUES (?, ?)');
          candidateIds.forEach((id) => insert.run(workflowId, id));
          addAudit(db, context, 'WORKFLOW_PUBLISH', 'WORKFLOW', workflowId, before, body);
          db.exec('COMMIT');
          emitBusinessEvent(context.tenantId, String(workflowId), 'WORKFLOW_CHANGED', { workflowId });
          return json(res, 200, listWorkflows(db, context.tenantId, context.storeId).find((item) => item.id === workflowId));
        } catch (error) {
          db.exec('ROLLBACK');
          throw error;
        }
      }

      if (req.method === 'POST' && path.match(/^\/api\/admin\/workflows\/\d+\/simulate$/)) {
        if (!context.authenticated || !hasPermission(context, 'WORKFLOW_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有工作流管理权限' });
        const body = await readJson(req);
        const results = (body.items || []).map((item) => {
          const dish = db.prepare('SELECT * FROM dishes WHERE id = ? AND tenant_id = ?').get(Number(item.dishId), context.tenantId);
          const workflow = dish && selectWorkflow(db, context.tenantId, body.storeId || context.storeId, dish.category_id);
          return { dishId: Number(item.dishId), dishName: dish?.name, workflow: workflow ? { id: workflow.id, name: workflow.name, version: workflow.version_no, groupId: workflow.group_id } : null };
        });
        return json(res, 200, { matched: results.every((item) => item.workflow), results });
      }

      if (req.method === 'POST' && (path === '/api/orders' || path === '/api/c/orders')) {
        const body = await readJson(req);
        const customerId = context.userId || body.customerId || 'customer-demo';
        const idempotencyKey = req.headers['idempotency-key'] || body.idempotencyKey || randomUUID();
        const existing = db.prepare('SELECT * FROM orders WHERE tenant_id = ? AND customer_id = ? AND idempotency_key = ?').get(context.tenantId, customerId, idempotencyKey);
        if (existing) return json(res, 200, decorateOrder(db, existing));
        const store = db.prepare("SELECT * FROM stores WHERE id = ? AND tenant_id = ? AND status = 'OPEN'").get(body.storeId || context.storeId, context.tenantId);
        if (!store) return json(res, 409, { code: 'STORE_CLOSED', message: '门店当前未营业' });
        const requested = Array.isArray(body.items) ? body.items.filter((item) => Number(item.quantity) > 0) : [];
        if (!requested.length) return json(res, 400, { code: 'EMPTY_CART', message: '购物车不能为空' });
        const dishes = new Map(listDishes(db, context.tenantId, store.id, false).map((dish) => [dish.id, dish]));
        const orderItems = requested.map((item) => ({ dish: dishes.get(Number(item.dishId)), quantity: Math.min(99, Math.floor(Number(item.quantity))) }));
        if (orderItems.some((item) => !item.dish)) return json(res, 409, { code: 'DISH_UNAVAILABLE', message: '部分菜品不可售，请刷新菜单' });
        const routed = orderItems.map((item) => ({ ...item, workflow: selectWorkflow(db, context.tenantId, store.id, item.dish.category_id) }));
        if (routed.some((item) => !item.workflow)) return json(res, 409, { code: 'ROUTING_FAILED', message: '部分菜品没有可用路由规则' });
        const timestamp = now();
        const orderId = randomUUID();
        const total = orderItems.reduce((sum, item) => sum + item.dish.price * item.quantity, 0);
        const createdWorkOrders = [];
        db.exec('BEGIN IMMEDIATE');
        try {
          db.prepare('INSERT INTO orders(id, order_no, tenant_id, store_id, customer_id, customer_name, order_type, note, status, total_amount, idempotency_key, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)').run(orderId, makeOrderNo(db), context.tenantId, store.id, customerId, body.customerName?.trim() || '顾客', ['DINE_IN', 'PICKUP'].includes(body.orderType) ? body.orderType : 'PICKUP', body.note?.trim() || '', 'PENDING_ACCEPTANCE', total, idempotencyKey, timestamp, timestamp);
          recordHistory(db, context.tenantId, orderId, null, 'PENDING_ACCEPTANCE', customerId, '下单成功');
          const addItem = db.prepare('INSERT INTO order_items(tenant_id, order_id, dish_id, category_id, dish_name, unit_price, quantity, snapshot_json, recipe_snapshot) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)');
          const grouped = new Map();
          for (const item of routed) {
            const snapshot = { dishId: item.dish.id, name: item.dish.name, category: item.dish.category, unitPrice: item.dish.price, recipeVersion: item.dish.recipeVersion };
            const result = addItem.run(context.tenantId, orderId, item.dish.id, item.dish.category_id, item.dish.name, item.dish.price, item.quantity, JSON.stringify(snapshot), JSON.stringify(item.dish.steps));
            const key = String(item.workflow.id);
            if (!grouped.has(key)) grouped.set(key, { workflow: item.workflow, items: [] });
            grouped.get(key).items.push({ id: Number(result.lastInsertRowid), quantity: item.quantity });
          }
          for (const group of grouped.values()) {
            const workOrderId = randomUUID();
            const candidates = db.prepare('SELECT worker_id FROM workflow_candidates WHERE workflow_id = ?').all(group.workflow.id);
            if (!candidates.length) throw new Error(`规则“${group.workflow.name}”没有候选处理人`);
            db.prepare('INSERT INTO work_orders(id, tenant_id, store_id, order_id, workflow_id, rule_version, group_id, status, version, required, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, 1, ?)').run(workOrderId, context.tenantId, store.id, orderId, group.workflow.id, group.workflow.version_no, group.workflow.group_id, 'PENDING', timestamp);
            const addCandidate = db.prepare('INSERT INTO work_order_candidates(tenant_id, work_order_id, worker_id) VALUES (?, ?, ?)');
            candidates.forEach((candidate) => addCandidate.run(context.tenantId, workOrderId, candidate.worker_id));
            const addWorkItem = db.prepare('INSERT INTO work_order_items(tenant_id, work_order_id, order_item_id, quantity) VALUES (?, ?, ?, ?)');
            group.items.forEach((item) => addWorkItem.run(context.tenantId, workOrderId, item.id, item.quantity));
            const targets = candidates.map((candidate) => candidate.worker_id);
            db.prepare('INSERT INTO route_records(tenant_id, order_id, work_order_id, workflow_id, workflow_version, rule_name, target_json, reason_json, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)').run(context.tenantId, orderId, workOrderId, group.workflow.id, group.workflow.version_no, group.workflow.name, JSON.stringify(targets), JSON.stringify({ categoryIds: [...new Set(group.items.map((item) => item.id))], priority: group.workflow.priority }), timestamp);
            addOutbox(db, context.tenantId, workOrderId, 'WORK_ORDER_CREATED', { workOrderId, orderId, candidateIds: targets });
            createdWorkOrders.push({ workOrderId, candidateIds: targets });
          }
          addAudit(db, { ...context, userId: customerId }, 'ORDER_CREATE', 'ORDER', orderId, null, { totalAmount: total, workOrderCount: createdWorkOrders.length });
          db.exec('COMMIT');
        } catch (error) {
          db.exec('ROLLBACK');
          throw error;
        }
        createdWorkOrders.forEach((workOrder) => broadcast('work-order-created', { ...workOrder, orderId }));
        broadcast('order-changed', { orderId });
        return json(res, 201, decorateOrder(db, db.prepare('SELECT * FROM orders WHERE id = ?').get(orderId)));
      }

      const cancelMatch = path.match(/^\/api\/c\/orders\/([^/]+)\/cancel$/);
      if (req.method === 'POST' && cancelMatch) {
        const body = await readJson(req);
        const order = db.prepare('SELECT * FROM orders WHERE id = ? AND tenant_id = ? AND customer_id = ?').get(cancelMatch[1], context.tenantId, context.userId);
        if (!order) return json(res, 404, { code: 'NOT_FOUND', message: '订单不存在' });
        if (order.status !== 'PENDING_ACCEPTANCE') return json(res, 409, { code: 'INVALID_STATUS', message: '当前订单不能取消' });
        db.exec('BEGIN');
        try {
          db.prepare("UPDATE work_orders SET status = 'CANCELED', version = version + 1 WHERE order_id = ? AND status = 'PENDING'").run(order.id);
          changeOrderStatus(db, context.tenantId, order.id, 'CANCELED', context.userId, body.reason?.trim() || '顾客取消');
          addAudit(db, context, 'ORDER_CANCEL', 'ORDER', order.id, order, { reason: body.reason });
          addOutbox(db, context.tenantId, order.id, 'ORDER_CANCELED', { orderId: order.id });
          db.exec('COMMIT');
        } catch (error) {
          db.exec('ROLLBACK');
          throw error;
        }
        broadcast('order-changed', { orderId: order.id });
        return json(res, 200, decorateOrder(db, db.prepare('SELECT * FROM orders WHERE id = ?').get(order.id)));
      }

      const acceptMatch = path.match(/^\/api\/(?:work-orders|b\/work-orders)\/([^/]+)\/accept$/);
      if (req.method === 'POST' && acceptMatch) {
        const body = await readJson(req);
        const workerId = body.workerId || context.userId;
        const workOrderId = acceptMatch[1];
        const candidate = db.prepare('SELECT w.* FROM work_order_candidates c JOIN workers w ON w.id = c.worker_id WHERE c.work_order_id = ? AND c.worker_id = ? AND c.tenant_id = ?').get(workOrderId, workerId, context.tenantId);
        if (!candidate) return json(res, 403, { code: 'NOT_CANDIDATE', message: '你不是这张工单的候选处理人' });
        const current = getWorkOrder(db, context.tenantId, workOrderId);
        if (!current) return json(res, 404, { code: 'NOT_FOUND', message: '工单不存在' });
        if (body.version !== undefined && Number(body.version) !== current.version) return json(res, 409, { code: 'VERSION_CONFLICT', message: '工单版本已变化，请刷新', workOrder: current });
        const result = db.prepare("UPDATE work_orders SET status = 'PROCESSING', assignee_id = ?, assignee_name = ?, accepted_at = ?, version = version + 1 WHERE id = ? AND tenant_id = ? AND status = 'PENDING' AND assignee_id IS NULL AND version = ?").run(candidate.id, candidate.name, now(), workOrderId, context.tenantId, current.version);
        if (!result.changes) {
          const latest = getWorkOrder(db, context.tenantId, workOrderId);
          return json(res, 409, { code: 'WORK_ORDER_ALREADY_ACCEPTED', message: `工单已被${latest?.assignee_name || '其他人'}接走`, workOrder: latest });
        }
        const accepted = getWorkOrder(db, context.tenantId, workOrderId);
        aggregateOrder(db, context.tenantId, accepted.order_id, workerId);
        addAudit(db, { ...context, userId: workerId }, 'WORK_ORDER_ACCEPT', 'WORK_ORDER', workOrderId, current, accepted);
        emitBusinessEvent(context.tenantId, workOrderId, 'WORK_ORDER_ACCEPTED', { workOrderId, assigneeId: candidate.id, assigneeName: candidate.name, orderId: accepted.order_id });
        broadcast('order-changed', { orderId: accepted.order_id });
        return json(res, 200, accepted);
      }

      const actionMatch = path.match(/^\/api\/(?:work-orders|b\/work-orders)\/([^/]+)\/(start|complete|report-exception)$/);
      if (req.method === 'POST' && actionMatch) {
        const body = await readJson(req);
        const workerId = body.workerId || context.userId;
        const workOrder = getWorkOrder(db, context.tenantId, actionMatch[1]);
        if (!workOrder) return json(res, 404, { code: 'NOT_FOUND', message: '工单不存在' });
        if (workOrder.assignee_id !== workerId) return json(res, 403, { code: 'NOT_ASSIGNEE', message: '只有接单人可以操作工单' });
        if (actionMatch[2] === 'start') return json(res, 200, workOrder);
        if (workOrder.status !== 'PROCESSING') return json(res, 409, { code: 'INVALID_STATUS', message: '当前工单不能执行此操作' });
        const nextStatus = actionMatch[2] === 'complete' ? 'COMPLETED' : 'EXCEPTION';
        const timestamp = now();
        const result = db.prepare(`UPDATE work_orders SET status = ?, completed_at = ?, exception_reason = ?, version = version + 1 WHERE id = ? AND tenant_id = ? AND status = 'PROCESSING' AND version = ?`).run(nextStatus, nextStatus === 'COMPLETED' ? timestamp : null, nextStatus === 'EXCEPTION' ? body.reason?.trim() || '未填写异常原因' : null, workOrder.id, context.tenantId, workOrder.version);
        if (!result.changes) return json(res, 409, { code: 'VERSION_CONFLICT', message: '工单状态已变化，请刷新' });
        aggregateOrder(db, context.tenantId, workOrder.order_id, workerId);
        const updated = getWorkOrder(db, context.tenantId, workOrder.id);
        addAudit(db, { ...context, userId: workerId }, `WORK_ORDER_${nextStatus}`, 'WORK_ORDER', workOrder.id, workOrder, updated);
        emitBusinessEvent(context.tenantId, workOrder.id, `WORK_ORDER_${nextStatus}`, { workOrderId: workOrder.id, orderId: workOrder.order_id });
        broadcast('order-changed', { orderId: workOrder.order_id });
        return json(res, 200, updated);
      }

      if (req.method === 'GET' && path === '/api/admin/dashboard') {
        if (!context.authenticated || !hasPermission(context, 'MONITOR_VIEW')) return json(res, 403, { code: 'FORBIDDEN', message: '没有运行监控权限' });
        const orderStats = db.prepare('SELECT status, COUNT(*) AS total FROM orders WHERE tenant_id = ? AND store_id = ? GROUP BY status').all(context.tenantId, context.storeId);
        const workStats = db.prepare('SELECT status, COUNT(*) AS total FROM work_orders WHERE tenant_id = ? AND store_id = ? GROUP BY status').all(context.tenantId, context.storeId);
        const oldest = db.prepare("SELECT MIN(created_at) AS value FROM work_orders WHERE tenant_id = ? AND store_id = ? AND status = 'PENDING'").get(context.tenantId, context.storeId).value;
        const outbox = db.prepare("SELECT status, COUNT(*) AS total FROM outbox_events WHERE tenant_id = ? GROUP BY status").all(context.tenantId);
        return json(res, 200, {
          orders: Object.fromEntries(orderStats.map((item) => [item.status, item.total])),
          workOrders: Object.fromEntries(workStats.map((item) => [item.status, item.total])),
          pendingWaitSeconds: oldest ? Math.max(0, Math.floor((Date.now() - new Date(oldest).getTime()) / 1000)) : 0,
          outbox: Object.fromEntries(outbox.map((item) => [item.status, item.total])),
          activeSessions: db.prepare('SELECT COUNT(*) AS total FROM sessions WHERE tenant_id = ? AND revoked_at IS NULL AND refresh_expires_at > ?').get(context.tenantId, now()).total,
          auditCount: db.prepare('SELECT COUNT(*) AS total FROM audit_logs WHERE tenant_id = ?').get(context.tenantId).total
        });
      }

      const adminCancelMatch = path.match(/^\/api\/admin\/orders\/([^/]+)\/cancel$/);
      if (req.method === 'POST' && adminCancelMatch) {
        if (!context.authenticated || !hasPermission(context, 'ORDER_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有订单管理权限' });
        const body = await readJson(req);
        if (!body.reason?.trim()) return json(res, 400, { code: 'REASON_REQUIRED', message: '取消必须填写原因' });
        const order = db.prepare('SELECT * FROM orders WHERE id = ? AND tenant_id = ? AND store_id = ?').get(adminCancelMatch[1], context.tenantId, context.storeId);
        if (!order) return json(res, 404, { code: 'NOT_FOUND', message: '订单不存在' });
        if (['COMPLETED', 'CANCELED'].includes(order.status)) return json(res, 409, { code: 'INVALID_STATUS', message: '当前订单不能取消' });
        db.exec('BEGIN');
        try {
          db.prepare("UPDATE work_orders SET status = 'CANCELED', version = version + 1 WHERE order_id = ? AND status NOT IN ('COMPLETED', 'CANCELED')").run(order.id);
          changeOrderStatus(db, context.tenantId, order.id, 'CANCELED', context.userId, body.reason.trim());
          addAudit(db, context, 'ADMIN_ORDER_CANCEL', 'ORDER', order.id, order, { reason: body.reason.trim() });
          addOutbox(db, context.tenantId, order.id, 'ORDER_CANCELED', { orderId: order.id, customerId: order.customer_id });
          db.exec('COMMIT');
          return json(res, 200, decorateOrder(db, db.prepare('SELECT * FROM orders WHERE id = ?').get(order.id)));
        } catch (error) {
          db.exec('ROLLBACK');
          throw error;
        }
      }

      const rerouteMatch = path.match(/^\/api\/admin\/orders\/([^/]+)\/reroute$/);
      if (req.method === 'POST' && rerouteMatch) {
        if (!context.authenticated || !hasPermission(context, 'ORDER_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有订单管理权限' });
        const body = await readJson(req);
        const order = db.prepare('SELECT * FROM orders WHERE id = ? AND tenant_id = ? AND store_id = ?').get(rerouteMatch[1], context.tenantId, context.storeId);
        const group = db.prepare('SELECT * FROM handling_groups WHERE id = ? AND tenant_id = ? AND store_id = ?').get(body.groupId, context.tenantId, context.storeId);
        const validWorkers = new Set(db.prepare('SELECT id FROM workers WHERE tenant_id = ? AND store_id = ?').all(context.tenantId, context.storeId).map((item) => item.id));
        const candidateIds = [...new Set(body.candidateIds || [])].filter((id) => validWorkers.has(id));
        if (!order || !group || !candidateIds.length) return json(res, 400, { code: 'INVALID_REROUTE', message: '订单、处理组或候选人无效' });
        if (!['ROUTING_FAILED', 'EXCEPTION', 'PENDING_ACCEPTANCE'].includes(order.status)) return json(res, 409, { code: 'INVALID_STATUS', message: '当前订单不能重新路由' });
        const workOrderId = randomUUID();
        const timestamp = now();
        db.exec('BEGIN');
        try {
          db.prepare("UPDATE work_orders SET status = 'CANCELED', required = 0, version = version + 1 WHERE order_id = ? AND status IN ('PENDING', 'EXCEPTION')").run(order.id);
          db.prepare('INSERT INTO work_orders(id, tenant_id, store_id, order_id, workflow_id, rule_version, group_id, status, version, required, created_at) VALUES (?, ?, ?, ?, NULL, NULL, ?, ?, 0, 1, ?)').run(workOrderId, context.tenantId, context.storeId, order.id, group.id, 'PENDING', timestamp);
          const addCandidate = db.prepare('INSERT INTO work_order_candidates(tenant_id, work_order_id, worker_id) VALUES (?, ?, ?)');
          candidateIds.forEach((workerId) => addCandidate.run(context.tenantId, workOrderId, workerId));
          const addItem = db.prepare('INSERT INTO work_order_items(tenant_id, work_order_id, order_item_id, quantity) VALUES (?, ?, ?, ?)');
          db.prepare('SELECT id, quantity FROM order_items WHERE order_id = ?').all(order.id).forEach((item) => addItem.run(context.tenantId, workOrderId, item.id, item.quantity));
          db.prepare('INSERT INTO route_records(tenant_id, order_id, work_order_id, workflow_id, workflow_version, rule_name, target_json, reason_json, created_at) VALUES (?, ?, ?, NULL, NULL, ?, ?, ?, ?)').run(context.tenantId, order.id, workOrderId, '管理员人工重路由', JSON.stringify(candidateIds), JSON.stringify({ operatorId: context.userId, reason: body.reason?.trim() || '人工处置' }), timestamp);
          changeOrderStatus(db, context.tenantId, order.id, 'PENDING_ACCEPTANCE', context.userId, body.reason?.trim() || '人工重新路由');
          addAudit(db, context, 'ORDER_REROUTE', 'ORDER', order.id, order, { workOrderId, groupId: group.id, candidateIds });
          addOutbox(db, context.tenantId, workOrderId, 'WORK_ORDER_CREATED', { workOrderId, orderId: order.id, candidateIds });
          db.exec('COMMIT');
          broadcast('work-order-created', { workOrderId, orderId: order.id, candidateIds });
          return json(res, 200, decorateOrder(db, db.prepare('SELECT * FROM orders WHERE id = ?').get(order.id)));
        } catch (error) {
          db.exec('ROLLBACK');
          throw error;
        }
      }

      const restoreMatch = path.match(/^\/api\/admin\/work-orders\/([^/]+)\/restore$/);
      if (req.method === 'POST' && restoreMatch) {
        if (!context.authenticated || !hasPermission(context, 'ORDER_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有订单管理权限' });
        const workOrder = getWorkOrder(db, context.tenantId, restoreMatch[1]);
        if (!workOrder || workOrder.status !== 'EXCEPTION') return json(res, 409, { code: 'INVALID_STATUS', message: '只有异常工单可以恢复' });
        db.prepare("UPDATE work_orders SET status = 'PROCESSING', exception_reason = NULL, version = version + 1 WHERE id = ? AND tenant_id = ? AND status = 'EXCEPTION'").run(workOrder.id, context.tenantId);
        aggregateOrder(db, context.tenantId, workOrder.order_id, context.userId);
        addAudit(db, context, 'WORK_ORDER_RESTORE', 'WORK_ORDER', workOrder.id, workOrder, getWorkOrder(db, context.tenantId, workOrder.id));
        addOutbox(db, context.tenantId, workOrder.id, 'WORK_ORDER_RESTORED', { workOrderId: workOrder.id, orderId: workOrder.order_id });
        return json(res, 200, getWorkOrder(db, context.tenantId, workOrder.id));
      }

      if (req.method === 'GET' && path === '/api/admin/stores') {
        if (!context.authenticated || !hasPermission(context, 'STORE_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有店铺管理权限' });
        return json(res, 200, db.prepare('SELECT * FROM stores WHERE tenant_id = ? ORDER BY name').all(context.tenantId).map((store) => ({ ...store, businessHours: parseJson(store.business_hours, {}) })));
      }
      if (req.method === 'POST' && path === '/api/admin/stores') {
        if (!context.authenticated || !hasPermission(context, 'STORE_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有店铺管理权限' });
        const body = await readJson(req);
        if (!body.name?.trim()) return json(res, 400, { code: 'INVALID_STORE', message: '店铺名称不能为空' });
        const id = body.id?.trim() || `store-${randomUUID()}`;
        db.prepare('INSERT INTO stores(id, tenant_id, name, status, business_hours, contact, pickup_note) VALUES (?, ?, ?, ?, ?, ?, ?)').run(id, context.tenantId, body.name.trim(), body.status || 'OPEN', JSON.stringify(body.businessHours || { start: '06:00', end: '23:00' }), body.contact?.trim() || '', body.pickupNote?.trim() || '');
        addAudit(db, context, 'STORE_CREATE', 'STORE', id, null, body);
        return json(res, 201, db.prepare('SELECT * FROM stores WHERE id = ?').get(id));
      }
      const storeAdminMatch = path.match(/^\/api\/admin\/stores\/([^/]+)$/);
      if (req.method === 'PUT' && storeAdminMatch) {
        if (!context.authenticated || !hasPermission(context, 'STORE_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有店铺管理权限' });
        const body = await readJson(req);
        const before = db.prepare('SELECT * FROM stores WHERE id = ? AND tenant_id = ?').get(storeAdminMatch[1], context.tenantId);
        if (!before) return json(res, 404, { code: 'NOT_FOUND', message: '店铺不存在' });
        db.prepare('UPDATE stores SET name = ?, status = ?, business_hours = ?, contact = ?, pickup_note = ? WHERE id = ? AND tenant_id = ?').run(body.name?.trim() || before.name, body.status || before.status, JSON.stringify(body.businessHours || parseJson(before.business_hours, {})), body.contact?.trim() ?? before.contact, body.pickupNote?.trim() ?? before.pickup_note, before.id, context.tenantId);
        const after = db.prepare('SELECT * FROM stores WHERE id = ?').get(before.id);
        addAudit(db, context, 'STORE_UPDATE', 'STORE', before.id, before, after);
        return json(res, 200, after);
      }

      if (req.method === 'GET' && path === '/api/admin/categories') {
        if (!context.authenticated || !hasPermission(context, 'DISH_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有菜品管理权限' });
        return json(res, 200, db.prepare('SELECT * FROM dish_categories WHERE tenant_id = ? ORDER BY sort_no, name').all(context.tenantId));
      }
      if (req.method === 'POST' && path === '/api/admin/categories') {
        if (!context.authenticated || !hasPermission(context, 'DISH_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有菜品管理权限' });
        const body = await readJson(req);
        if (!body.name?.trim()) return json(res, 400, { code: 'INVALID_CATEGORY', message: '分类名称不能为空' });
        const id = body.id?.trim() || `cat-${randomUUID()}`;
        db.prepare('INSERT INTO dish_categories(id, tenant_id, name, sort_no, status) VALUES (?, ?, ?, ?, ?)').run(id, context.tenantId, body.name.trim(), Number(body.sortNo) || 0, body.status || 'ACTIVE');
        addAudit(db, context, 'CATEGORY_CREATE', 'CATEGORY', id, null, body);
        return json(res, 201, db.prepare('SELECT * FROM dish_categories WHERE id = ?').get(id));
      }
      const categoryAdminMatch = path.match(/^\/api\/admin\/categories\/([^/]+)$/);
      if (req.method === 'PUT' && categoryAdminMatch) {
        if (!context.authenticated || !hasPermission(context, 'DISH_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有菜品管理权限' });
        const body = await readJson(req);
        const result = db.prepare('UPDATE dish_categories SET name = ?, sort_no = ?, status = ? WHERE id = ? AND tenant_id = ?').run(body.name?.trim(), Number(body.sortNo) || 0, body.status || 'ACTIVE', categoryAdminMatch[1], context.tenantId);
        return result.changes ? json(res, 200, db.prepare('SELECT * FROM dish_categories WHERE id = ?').get(categoryAdminMatch[1])) : json(res, 404, { code: 'NOT_FOUND', message: '分类不存在' });
      }

      if (req.method === 'GET' && path === '/api/admin/roles') {
        if (!context.authenticated || !hasPermission(context, 'ROLE_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有角色管理权限' });
        return json(res, 200, db.prepare('SELECT * FROM roles WHERE tenant_id = ? ORDER BY name').all(context.tenantId).map((role) => ({ ...role, permissions: parseJson(role.permissions, []) })));
      }

      if (req.method === 'GET' && path === '/api/admin/users') {
        if (!context.authenticated || !hasPermission(context, 'USER_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有用户管理权限' });
        const users = db.prepare('SELECT * FROM users WHERE tenant_id = ? ORDER BY created_at DESC').all(context.tenantId).map((user) => publicUser(db, user));
        return json(res, 200, users);
      }
      if (req.method === 'POST' && path === '/api/admin/users') {
        if (!context.authenticated || !hasPermission(context, 'USER_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有用户管理权限' });
        const body = await readJson(req);
        const role = db.prepare('SELECT * FROM roles WHERE id = ? AND tenant_id = ?').get(body.roleId, context.tenantId);
        if (!body.account?.trim() || !body.name?.trim() || !role) return json(res, 400, { code: 'INVALID_USER', message: '账号、姓名和角色不能为空' });
        const id = body.id?.trim() || randomUUID();
        const timestamp = now();
        db.exec('BEGIN');
        try {
          db.prepare('INSERT INTO users(id, tenant_id, account, mobile, name, password_hash, user_type, role_id, status, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)').run(id, context.tenantId, body.account.trim(), body.mobile?.trim() || null, body.name.trim(), hashPassword(body.password || 'ChangeMe123'), body.userType || 'MERCHANT', role.id, body.status || 'ACTIVE', timestamp, timestamp);
          const addStore = db.prepare('INSERT INTO user_stores(tenant_id, user_id, store_id) VALUES (?, ?, ?)');
          [...new Set(body.storeIds || [])].forEach((storeId) => addStore.run(context.tenantId, id, storeId));
          if (body.userType === 'MERCHANT' && body.groupId) {
            const group = db.prepare('SELECT * FROM handling_groups WHERE id = ? AND tenant_id = ?').get(body.groupId, context.tenantId);
            if (!group) throw new Error('处理组不存在');
            db.prepare('INSERT INTO workers(id, tenant_id, store_id, name, group_id, group_name, permissions, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?)').run(id, context.tenantId, group.store_id, body.name.trim(), group.id, group.name, role.permissions, body.status || 'ACTIVE');
          }
          addAudit(db, context, 'USER_CREATE', 'USER', id, null, { ...body, password: undefined });
          db.exec('COMMIT');
          return json(res, 201, publicUser(db, db.prepare('SELECT * FROM users WHERE id = ?').get(id)));
        } catch (error) {
          db.exec('ROLLBACK');
          throw error;
        }
      }
      const userAdminMatch = path.match(/^\/api\/admin\/users\/([^/]+)$/);
      if (req.method === 'PUT' && userAdminMatch) {
        if (!context.authenticated || !hasPermission(context, 'USER_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有用户管理权限' });
        const body = await readJson(req);
        const before = db.prepare('SELECT * FROM users WHERE id = ? AND tenant_id = ?').get(userAdminMatch[1], context.tenantId);
        if (!before) return json(res, 404, { code: 'NOT_FOUND', message: '用户不存在' });
        const passwordHash = body.password ? hashPassword(body.password) : before.password_hash;
        db.exec('BEGIN');
        try {
          db.prepare('UPDATE users SET name = ?, mobile = ?, role_id = ?, status = ?, password_hash = ?, updated_at = ? WHERE id = ? AND tenant_id = ?').run(body.name?.trim() || before.name, body.mobile?.trim() ?? before.mobile, body.roleId || before.role_id, body.status || before.status, passwordHash, now(), before.id, context.tenantId);
          db.prepare('DELETE FROM user_stores WHERE user_id = ?').run(before.id);
          const addStore = db.prepare('INSERT INTO user_stores(tenant_id, user_id, store_id) VALUES (?, ?, ?)');
          [...new Set(body.storeIds || [])].forEach((storeId) => addStore.run(context.tenantId, before.id, storeId));
          if (body.status === 'DISABLED') db.prepare('UPDATE sessions SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL').run(now(), before.id);
          addAudit(db, context, 'USER_UPDATE', 'USER', before.id, publicUser(db, before), { ...body, password: undefined });
          db.exec('COMMIT');
          return json(res, 200, publicUser(db, db.prepare('SELECT * FROM users WHERE id = ?').get(before.id)));
        } catch (error) {
          db.exec('ROLLBACK');
          throw error;
        }
      }

      if (req.method === 'POST' && path === '/api/admin/handling-groups') {
        if (!context.authenticated || !hasPermission(context, 'USER_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有处理组管理权限' });
        const body = await readJson(req);
        if (!body.name?.trim()) return json(res, 400, { code: 'INVALID_GROUP', message: '处理组名称不能为空' });
        const id = body.id?.trim() || `group-${randomUUID()}`;
        db.prepare('INSERT INTO handling_groups(id, tenant_id, store_id, name, terminal_types) VALUES (?, ?, ?, ?, ?)').run(id, context.tenantId, body.storeId || context.storeId, body.name.trim(), JSON.stringify(body.terminalTypes || ['ANDROID_B', 'PC']));
        addAudit(db, context, 'GROUP_CREATE', 'HANDLING_GROUP', id, null, body);
        return json(res, 201, db.prepare('SELECT * FROM handling_groups WHERE id = ?').get(id));
      }
      const groupAdminMatch = path.match(/^\/api\/admin\/handling-groups\/([^/]+)$/);
      if (req.method === 'PUT' && groupAdminMatch) {
        if (!context.authenticated || !hasPermission(context, 'USER_MANAGE')) return json(res, 403, { code: 'FORBIDDEN', message: '没有处理组管理权限' });
        const body = await readJson(req);
        const result = db.prepare('UPDATE handling_groups SET name = ?, terminal_types = ? WHERE id = ? AND tenant_id = ?').run(body.name?.trim(), JSON.stringify(body.terminalTypes || ['ANDROID_B', 'PC']), groupAdminMatch[1], context.tenantId);
        return result.changes ? json(res, 200, db.prepare('SELECT * FROM handling_groups WHERE id = ?').get(groupAdminMatch[1])) : json(res, 404, { code: 'NOT_FOUND', message: '处理组不存在' });
      }

      if (req.method === 'GET' && path === '/api/admin/audit-logs') {
        if (!context.authenticated || !hasPermission(context, 'AUDIT_VIEW')) return json(res, 403, { code: 'FORBIDDEN', message: '没有审计查看权限' });
        return json(res, 200, db.prepare('SELECT * FROM audit_logs WHERE tenant_id = ? ORDER BY id DESC LIMIT 500').all(context.tenantId));
      }
      if (req.method === 'GET' && path === '/api/admin/outbox') {
        if (!context.authenticated || !hasPermission(context, 'MONITOR_VIEW')) return json(res, 403, { code: 'FORBIDDEN', message: '没有运行监控权限' });
        return json(res, 200, db.prepare('SELECT * FROM outbox_events WHERE tenant_id = ? ORDER BY id DESC LIMIT 500').all(context.tenantId).map((event) => ({ ...event, payload: parseJson(event.payload, {}) })));
      }
      const outboxRetryMatch = path.match(/^\/api\/admin\/outbox\/(\d+)\/retry$/);
      if (req.method === 'POST' && outboxRetryMatch) {
        if (!context.authenticated || !hasPermission(context, 'MONITOR_VIEW')) return json(res, 403, { code: 'FORBIDDEN', message: '没有运行监控权限' });
        const result = db.prepare("UPDATE outbox_events SET status = 'RETRY', next_retry_at = ?, retry_count = retry_count + 1 WHERE id = ? AND tenant_id = ? AND status IN ('FAILED', 'DEAD', 'RETRY')").run(now(), Number(outboxRetryMatch[1]), context.tenantId);
        return result.changes ? json(res, 200, { retried: true }) : json(res, 409, { code: 'INVALID_STATUS', message: '该事件当前不能重试' });
      }
      if (req.method === 'GET' && path === '/api/admin/notification-logs') {
        if (!context.authenticated || !hasPermission(context, 'MONITOR_VIEW')) return json(res, 403, { code: 'FORBIDDEN', message: '没有运行监控权限' });
        return json(res, 200, db.prepare('SELECT * FROM notification_logs WHERE tenant_id = ? ORDER BY id DESC LIMIT 500').all(context.tenantId));
      }
      if (req.method === 'GET' && path === '/api/admin/handling-groups') {
        if (!context.authenticated || (!hasPermission(context, 'USER_MANAGE') && !hasPermission(context, 'WORKFLOW_MANAGE'))) return json(res, 403, { code: 'FORBIDDEN', message: '没有处理组查看权限' });
        return json(res, 200, db.prepare('SELECT * FROM handling_groups WHERE tenant_id = ? AND store_id = ? ORDER BY name').all(context.tenantId, context.storeId).map((group) => ({ ...group, terminalTypes: parseJson(group.terminal_types, []) })));
      }

      if (path.startsWith('/api/')) return json(res, 404, { code: 'NOT_FOUND', message: '接口不存在' });
      if (!serveStatic(req, res, publicDir)) json(res, 404, { message: '页面不存在' });
    } catch (error) {
      console.error(error);
      json(res, 500, { code: 'SERVER_ERROR', message: error.message || '服务器内部错误' });
    }
  });

  return {
    server,
    db,
    close() {
      clearInterval(outboxTimer);
      for (const stream of streams) stream.end();
      db.close();
    }
  };
}
