import crypto from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";

const tursoUrl = (process.env.TURSO_DATABASE_URL || "").trim();
const tursoAuthToken = (process.env.TURSO_AUTH_TOKEN || "").trim();
const isTursoEnabled = Boolean(tursoUrl && tursoAuthToken);

const defaultDbPath = isTursoEnabled
  ? path.join(os.tmpdir(), "zeno_turso_cache.db")
  : process.env.PREFIX?.includes("com.termux")
    ? path.join(os.homedir(), ".zeno-backend", "zeno.db")
    : "./data/zeno.db";

const dbPath = path.resolve(process.env.DB_PATH || defaultDbPath);
fs.mkdirSync(path.dirname(dbPath), { recursive: true });

if (isTursoEnabled && !process.env.DB_PATH) {
  for (const suffix of ["", "-wal", "-shm"]) {
    try { fs.unlinkSync(dbPath + suffix); } catch {}
  }
}

const rawDb = new DatabaseSync(dbPath);
try {
  rawDb.exec("PRAGMA journal_mode = WAL;");
} catch {
  rawDb.exec("PRAGMA journal_mode = DELETE;");
}

const SCHEMA_SQL = `
  PRAGMA foreign_keys = ON;

  CREATE TABLE IF NOT EXISTS admins (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    username TEXT UNIQUE NOT NULL,
    password_hash TEXT NOT NULL,
    salt TEXT NOT NULL,
    role TEXT NOT NULL DEFAULT 'super_admin',
    is_active INTEGER NOT NULL DEFAULT 1,
    last_login_at INTEGER,
    created_at INTEGER NOT NULL
  );

  CREATE TABLE IF NOT EXISTS users (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    username TEXT UNIQUE NOT NULL,
    account_code TEXT UNIQUE,
    sub_token TEXT UNIQUE NOT NULL,
    auth_token_hash TEXT,
    device_label TEXT NOT NULL DEFAULT '',
    last_ip TEXT NOT NULL DEFAULT '',
    is_active INTEGER NOT NULL DEFAULT 1,
    expires_at INTEGER,
    data_limit_bytes INTEGER NOT NULL DEFAULT 0,
    used_bytes INTEGER NOT NULL DEFAULT 0,
    last_fetched_at INTEGER,
    created_at INTEGER NOT NULL
  );

  CREATE TABLE IF NOT EXISTS subscription_plans (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    default_duration_days INTEGER NOT NULL DEFAULT 7,
    data_limit_bytes INTEGER NOT NULL DEFAULT 0,
    is_active INTEGER NOT NULL DEFAULT 1,
    created_at INTEGER NOT NULL
  );

  CREATE TABLE IF NOT EXISTS config_groups (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    is_active INTEGER NOT NULL DEFAULT 1,
    created_at INTEGER NOT NULL
  );

  CREATE TABLE IF NOT EXISTS plan_config_groups (
    plan_id INTEGER NOT NULL REFERENCES subscription_plans(id) ON DELETE CASCADE,
    group_id INTEGER NOT NULL REFERENCES config_groups(id) ON DELETE CASCADE,
    PRIMARY KEY (plan_id, group_id)
  );

  CREATE TABLE IF NOT EXISTS nodes (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    protocol TEXT NOT NULL,
    uri TEXT NOT NULL,
    group_id INTEGER REFERENCES config_groups(id) ON DELETE SET NULL,
    country_code TEXT NOT NULL DEFAULT 'UN',
    sort_order INTEGER NOT NULL DEFAULT 0,
    is_enabled INTEGER NOT NULL DEFAULT 1,
    updated_at INTEGER,
    created_at INTEGER NOT NULL
  );

  CREATE TABLE IF NOT EXISTS user_entitlements (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    plan_id INTEGER REFERENCES subscription_plans(id) ON DELETE SET NULL,
    status TEXT NOT NULL DEFAULT 'active',
    starts_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL,
    granted_by_admin_id INTEGER REFERENCES admins(id) ON DELETE SET NULL,
    grant_reason TEXT NOT NULL DEFAULT '',
    revoked_at INTEGER,
    revoked_reason TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL
  );

  CREATE TABLE IF NOT EXISTS notifications (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id INTEGER REFERENCES users(id) ON DELETE CASCADE,
    type TEXT NOT NULL DEFAULT 'info',
    title TEXT NOT NULL,
    message TEXT NOT NULL,
    metadata_json TEXT NOT NULL DEFAULT '{}',
    created_at INTEGER NOT NULL
  );

  CREATE TABLE IF NOT EXISTS notification_reads (
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    notification_id INTEGER NOT NULL REFERENCES notifications(id) ON DELETE CASCADE,
    read_at INTEGER NOT NULL,
    PRIMARY KEY (user_id, notification_id)
  );

  CREATE TABLE IF NOT EXISTS admin_audit_logs (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    admin_id INTEGER REFERENCES admins(id) ON DELETE SET NULL,
    admin_username TEXT NOT NULL,
    action TEXT NOT NULL,
    target_type TEXT NOT NULL,
    target_id TEXT NOT NULL,
    details_json TEXT NOT NULL DEFAULT '{}',
    ip_address TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL
  );

  CREATE TABLE IF NOT EXISTS announcements (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    title TEXT NOT NULL DEFAULT '',
    message TEXT NOT NULL DEFAULT '',
    updated_at INTEGER NOT NULL DEFAULT 0
  );

  INSERT OR IGNORE INTO announcements (id, title, message, updated_at) VALUES (1, '', '', 0);
`;

rawDb.exec(SCHEMA_SQL);

function addColumnIfMissing(table, column, definition) {
  const cols = rawDb.prepare(`PRAGMA table_info(${table})`).all();
  if (!cols.some((c) => c.name === column)) {
    rawDb.exec(`ALTER TABLE ${table} ADD COLUMN ${column} ${definition};`);
  }
}

addColumnIfMissing("users", "account_code", "TEXT");
addColumnIfMissing("users", "auth_token_hash", "TEXT");
addColumnIfMissing("users", "device_label", "TEXT NOT NULL DEFAULT ''");
addColumnIfMissing("nodes", "group_id", "INTEGER");

let tursoClient = null;
let writeQueue = Promise.resolve();

function normalizeArg(v) {
  if (v === undefined) return null;
  if (typeof v === "bigint") return Number(v);
  return v;
}

function enqueueTursoWrite(sql, args = []) {
  if (!tursoClient) return;
  const cleanArgs = args.map(normalizeArg);
  writeQueue = writeQueue
    .then(() => tursoClient.execute({ sql, args: cleanArgs }))
    .catch((err) => {
      console.error("[Turso Sync Error]", err?.message || err);
    });
}

if (isTursoEnabled) {
  const { createClient } = await import("@libsql/client");
  tursoClient = createClient({ url: tursoUrl, authToken: tursoAuthToken });

  const schemaStatements = SCHEMA_SQL
    .split(";")
    .map((s) => s.trim())
    .filter((s) => s && !s.toUpperCase().startsWith("PRAGMA"));

  for (const stmt of schemaStatements) {
    await tursoClient.execute(stmt);
  }

  const tablesInOrder = [
    "admins",
    "users",
    "subscription_plans",
    "config_groups",
    "plan_config_groups",
    "nodes",
    "user_entitlements",
    "notifications",
    "notification_reads",
    "admin_audit_logs",
    "announcements",
  ];

  rawDb.exec("PRAGMA foreign_keys = OFF;");
  for (const table of tablesInOrder) {
    const res = await tursoClient.execute(`SELECT * FROM ${table}`);
    rawDb.exec(`DELETE FROM ${table};`);
    if (res.rows.length > 0 && res.columns.length > 0) {
      const cols = res.columns;
      const placeholders = cols.map(() => "?").join(", ");
      const insertStmt = rawDb.prepare(
        `INSERT OR REPLACE INTO ${table} (${cols.join(", ")}) VALUES (${placeholders})`
      );
      for (const row of res.rows) {
        const vals = cols.map((c) => {
          const val = row[c];
          return val === undefined ? null : val;
        });
        insertStmt.run(...vals);
      }
    }
  }
  rawDb.exec("PRAGMA foreign_keys = ON;");
  console.log("[DB] Synced 11 tables from Turso cloud database.");
}

const WRITE_REGEX = /^\s*(INSERT|UPDATE|DELETE|REPLACE|CREATE|ALTER|DROP)\b/i;

export const db = {
  exec(sql) {
    const out = rawDb.exec(sql);
    if (tursoClient && WRITE_REGEX.test(sql)) {
      enqueueTursoWrite(sql, []);
    }
    return out;
  },
  prepare(sql) {
    const stmt = rawDb.prepare(sql);
    const isWrite = WRITE_REGEX.test(sql);
    return {
      get(...args) {
        return stmt.get(...args);
      },
      all(...args) {
        return stmt.all(...args);
      },
      run(...args) {
        const info = stmt.run(...args);
        if (tursoClient && isWrite) {
          enqueueTursoWrite(sql, args);
        }
        return info;
      },
    };
  },
};

export function generateAccountCode() {
  for (let i = 0; i < 20; i++) {
    const code = "ZENO-" + crypto.randomInt(100000, 999999);
    const exists = db.prepare("SELECT id FROM users WHERE account_code = ?").get(code);
    if (!exists) return code;
  }
  return "ZENO-" + Date.now().toString().slice(-6);
}

export function hashToken(rawToken) {
  return crypto.createHash("sha256").update(String(rawToken)).digest("hex");
}

// Backfill account_code for any legacy users created before v1.1
const legacyUsers = db.prepare("SELECT id FROM users WHERE account_code IS NULL OR account_code = ''").all();
for (const u of legacyUsers) {
  db.prepare("UPDATE users SET account_code = ? WHERE id = ?").run(generateAccountCode(), u.id);
}

// Seed initial default config group & free subscription plan if database has none
const planCount = db.prepare("SELECT COUNT(*) AS c FROM subscription_plans").get().c;
if (planCount === 0) {
  const now = Date.now();
  const groupInfo = db
    .prepare("INSERT INTO config_groups (name, description, is_active, created_at) VALUES (?, ?, 1, ?)")
    .run("Free & Standard Servers", "Default server pool for granted ZENO VPN subscriptions", now);
  const planInfo = db
    .prepare(
      "INSERT INTO subscription_plans (name, description, default_duration_days, data_limit_bytes, is_active, created_at) VALUES (?, ?, ?, 0, 1, ?)"
    )
    .run("Free Pass", "Complimentary VPN access granted by ZENO Admin", 7, now);
  db.prepare("INSERT OR IGNORE INTO plan_config_groups (plan_id, group_id) VALUES (?, ?)").run(
    planInfo.lastInsertRowid,
    groupInfo.lastInsertRowid
  );
  // Attach any pre-existing nodes to the default group
  db.prepare("UPDATE nodes SET group_id = ? WHERE group_id IS NULL").run(groupInfo.lastInsertRowid);
}

export function syncExpiredEntitlements(userId = null) {
  const now = Date.now();
  if (userId) {
    db.prepare(
      "UPDATE user_entitlements SET status = 'expired' WHERE user_id = ? AND status = 'active' AND expires_at <= ?"
    ).run(userId, now);
  } else {
    db.prepare("UPDATE user_entitlements SET status = 'expired' WHERE status = 'active' AND expires_at <= ?").run(now);
  }
}

export function writeAuditLog({ adminId, adminUsername, action, targetType, targetId, details = {}, ipAddress = "" }) {
  db.prepare(
    `INSERT INTO admin_audit_logs (admin_id, admin_username, action, target_type, target_id, details_json, ip_address, created_at)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?)`
  ).run(
    adminId ?? null,
    adminUsername || "system",
    action,
    targetType,
    String(targetId),
    JSON.stringify(details),
    String(ipAddress || "").slice(0, 64),
    Date.now()
  );
}
