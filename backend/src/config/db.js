const fs = require('fs');
const path = require('path');
const initSqlJs = require('sql.js');
const bcrypt = require('bcryptjs');
const { v4: uuidv4 } = require('uuid');

let db = null;
let dbFilePath = null;

function saveDatabase() {
  if (!db || !dbFilePath) return;
  const dir = path.dirname(dbFilePath);
  if (!fs.existsSync(dir)) {
    fs.mkdirSync(dir, { recursive: true });
  }
  const data = db.export();
  fs.writeFileSync(dbFilePath, Buffer.from(data));
}

function queryAll(sql, params = []) {
  const stmt = db.prepare(sql);
  stmt.bind(params);
  const rows = [];
  while (stmt.step()) {
    rows.push(stmt.getAsObject());
  }
  stmt.free();
  return rows;
}

function queryOne(sql, params = []) {
  const rows = queryAll(sql, params);
  return rows.length > 0 ? rows[0] : null;
}

function execute(sql, params = []) {
  const stmt = db.prepare(sql);
  stmt.bind(params);
  stmt.step();
  stmt.free();
  saveDatabase();
}

async function initDatabase() {
  const SQL = await initSqlJs();
  dbFilePath = path.resolve(process.cwd(), process.env.DB_PATH || './data/zeno.sqlite');

  if (fs.existsSync(dbFilePath)) {
    const fileBuffer = fs.readFileSync(dbFilePath);
    db = new SQL.Database(fileBuffer);
  } else {
    db = new SQL.Database();
  }

  db.run(`
    CREATE TABLE IF NOT EXISTS users (
      id TEXT PRIMARY KEY,
      username TEXT UNIQUE NOT NULL,
      email TEXT,
      password_hash TEXT NOT NULL,
      role TEXT NOT NULL DEFAULT 'user',
      status TEXT NOT NULL DEFAULT 'active',
      created_at TEXT NOT NULL,
      updated_at TEXT NOT NULL
    );
  `);

  db.run(`
    CREATE TABLE IF NOT EXISTS subscriptions (
      id TEXT PRIMARY KEY,
      user_id TEXT NOT NULL,
      sub_token TEXT UNIQUE NOT NULL,
      plan_name TEXT NOT NULL DEFAULT 'ZENO Standard',
      sub_url TEXT,
      raw_nodes TEXT NOT NULL DEFAULT '[]',
      data_limit_gb REAL NOT NULL DEFAULT 100,
      data_used_gb REAL NOT NULL DEFAULT 0,
      status TEXT NOT NULL DEFAULT 'active',
      expires_at TEXT NOT NULL,
      created_at TEXT NOT NULL,
      updated_at TEXT NOT NULL,
      FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
    );
  `);

  db.run(`
    CREATE TABLE IF NOT EXISTS audit_logs (
      id TEXT PRIMARY KEY,
      admin_id TEXT,
      admin_username TEXT NOT NULL,
      action TEXT NOT NULL,
      target_type TEXT NOT NULL,
      target_id TEXT,
      details TEXT,
      ip_address TEXT,
      created_at TEXT NOT NULL
    );
  `);

  // Seed default admin if none exists
  const adminUser = (process.env.ADMIN_USERNAME || 'admin').trim();
  const adminPass = process.env.ADMIN_INITIAL_PASSWORD || 'ZenoAdmin@2026!';
  const existingAdmin = queryOne('SELECT id FROM users WHERE username = ?', [adminUser]);

  if (!existingAdmin) {
    const now = new Date().toISOString();
    const adminId = uuidv4();
    const hash = await bcrypt.hash(adminPass, 12);
    execute(
      `INSERT INTO users (id, username, email, password_hash, role, status, created_at, updated_at)
       VALUES (?, ?, ?, ?, 'admin', 'active', ?, ?)`,
      [adminId, adminUser, 'admin@zenovpn.local', hash, now, now]
    );
    console.log(`[DB] Seeded initial admin account: ${adminUser}`);
  }

  saveDatabase();
  return db;
}

function logAudit({ adminId, adminUsername, action, targetType, targetId = null, details = '', ip = '' }) {
  try {
    execute(
      `INSERT INTO audit_logs (id, admin_id, admin_username, action, target_type, target_id, details, ip_address, created_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
      [uuidv4(), adminId || null, adminUsername || 'system', action, targetType, targetId, details, ip, new Date().toISOString()]
    );
  } catch (err) {
    console.error('[AuditLog Error]', err.message);
  }
}

module.exports = {
  initDatabase,
  queryAll,
  queryOne,
  execute,
  logAudit
};
