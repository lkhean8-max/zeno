import { Hono } from "hono";
import { cors } from "hono/cors";
import { createClient } from "@libsql/client/web";

const app = new Hono();
app.use("*", cors({ origin: "*" }));

let dbClient = null;
let initialized = false;

function getDb(env) {
  if (!dbClient) {
    const url = (env.TURSO_DATABASE_URL || "").replace(/^libsql:\/\//, "https://");
    dbClient = createClient({
      url,
      authToken: env.TURSO_AUTH_TOKEN,
    });
  }
  return dbClient;
}

function toHex(buf) {
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function randomHex(bytes = 16) {
  const arr = new Uint8Array(bytes);
  crypto.getRandomValues(arr);
  return toHex(arr);
}

function randomInt(min, max) {
  const arr = new Uint32Array(1);
  crypto.getRandomValues(arr);
  return min + (arr[0] % (max - min));
}

function generateAccountCode() {
  const chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  const arr = new Uint8Array(6);
  crypto.getRandomValues(arr);
  return "ZENO-" + [...arr].map((b) => chars[b % chars.length]).join("");
}

async function hashToken(token) {
  const data = new TextEncoder().encode(String(token));
  const digest = await crypto.subtle.digest("SHA-256", data);
  return toHex(digest);
}

async function hashPassword(password, salt = randomHex(16)) {
  const enc = new TextEncoder();
  const key = await crypto.subtle.importKey("raw", enc.encode(password), "PBKDF2", false, ["deriveBits"]);
  const bits = await crypto.subtle.deriveBits(
    { name: "PBKDF2", salt: enc.encode(salt), iterations: 100000, hash: "SHA-512" },
    key,
    512
  );
  return { salt, hash: toHex(bits) };
}

async function verifyPassword(password, salt, expectedHash) {
  if (!password || !salt || !expectedHash) return false;
  const { hash } = await hashPassword(password, salt);
  if (hash.length !== expectedHash.length) return false;
  let diff = 0;
  for (let i = 0; i < hash.length; i++) diff |= hash.charCodeAt(i) ^ expectedHash.charCodeAt(i);
  return diff === 0;
}

function b64urlEncode(str) {
  return btoa(unescape(encodeURIComponent(str))).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function b64urlDecode(b64) {
  const norm = b64.replace(/-/g, "+").replace(/_/g, "/");
  const pad = norm.length % 4 === 0 ? "" : "=".repeat(4 - (norm.length % 4));
  return decodeURIComponent(escape(atob(norm + pad)));
}

async function signJwt(payload, secret) {
  const header = b64urlEncode(JSON.stringify({ alg: "HS256", typ: "JWT" }));
  const body = b64urlEncode(
    JSON.stringify({ ...payload, iat: Math.floor(Date.now() / 1000), exp: Math.floor(Date.now() / 1000) + 86400 })
  );
  const enc = new TextEncoder();
  const key = await crypto.subtle.importKey("raw", enc.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sigBuf = await crypto.subtle.sign("HMAC", key, enc.encode(`${header}.${body}`));
  const sig = btoa(String.fromCharCode(...new Uint8Array(sigBuf))).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  return `${header}.${body}.${sig}`;
}

async function verifyJwt(token, secret) {
  const parts = String(token || "").split(".");
  if (parts.length !== 3) return null;
  const enc = new TextEncoder();
  const key = await crypto.subtle.importKey("raw", enc.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sigBuf = await crypto.subtle.sign("HMAC", key, enc.encode(`${parts[0]}.${parts[1]}`));
  const expectedSig = btoa(String.fromCharCode(...new Uint8Array(sigBuf))).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  if (parts[2] !== expectedSig) return null;
  try {
    const data = JSON.parse(b64urlDecode(parts[1]));
    if (data.exp && data.exp < Math.floor(Date.now() / 1000)) return null;
    return data;
  } catch {
    return null;
  }
}

function getClientIp(c) {
  return c.req.header("cf-connecting-ip") || (c.req.header("x-forwarded-for") || "").split(",")[0].trim() || "";
}

async function ensureSchemaAndBootstrap(env) {
  if (initialized) return;
  const db = getDb(env);
  const stmts = [
    `CREATE TABLE IF NOT EXISTS admins (id INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT NOT NULL UNIQUE, password_hash TEXT NOT NULL, salt TEXT NOT NULL, role TEXT NOT NULL DEFAULT 'super_admin', is_active INTEGER NOT NULL DEFAULT 1, last_login_at INTEGER, created_at INTEGER NOT NULL)`,
    `CREATE TABLE IF NOT EXISTS users (id INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT NOT NULL UNIQUE, account_code TEXT UNIQUE, sub_token TEXT NOT NULL UNIQUE, auth_token_hash TEXT, device_label TEXT DEFAULT '', last_ip TEXT DEFAULT '', is_active INTEGER NOT NULL DEFAULT 1, expires_at INTEGER, data_limit_bytes INTEGER DEFAULT 0, used_bytes INTEGER DEFAULT 0, last_fetched_at INTEGER, created_at INTEGER NOT NULL)`,
    `CREATE TABLE IF NOT EXISTS subscription_plans (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE, description TEXT NOT NULL DEFAULT '', default_duration_days INTEGER NOT NULL DEFAULT 30, data_limit_bytes INTEGER NOT NULL DEFAULT 0, is_active INTEGER NOT NULL DEFAULT 1, created_at INTEGER NOT NULL)`,
    `CREATE TABLE IF NOT EXISTS config_groups (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE, description TEXT NOT NULL DEFAULT '', is_active INTEGER NOT NULL DEFAULT 1, created_at INTEGER NOT NULL)`,
    `CREATE TABLE IF NOT EXISTS plan_config_groups (plan_id INTEGER NOT NULL, group_id INTEGER NOT NULL, PRIMARY KEY (plan_id, group_id))`,
    `CREATE TABLE IF NOT EXISTS nodes (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, protocol TEXT NOT NULL, uri TEXT NOT NULL, group_id INTEGER, country_code TEXT NOT NULL DEFAULT 'UN', sort_order INTEGER NOT NULL DEFAULT 0, is_enabled INTEGER NOT NULL DEFAULT 1, updated_at INTEGER, created_at INTEGER NOT NULL)`,
    `CREATE TABLE IF NOT EXISTS user_entitlements (id INTEGER PRIMARY KEY AUTOINCREMENT, user_id INTEGER NOT NULL, plan_id INTEGER, status TEXT NOT NULL DEFAULT 'active', starts_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, granted_by_admin_id INTEGER, grant_reason TEXT NOT NULL DEFAULT '', revoked_at INTEGER, revoked_reason TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL)`,
    `CREATE TABLE IF NOT EXISTS notifications (id INTEGER PRIMARY KEY AUTOINCREMENT, user_id INTEGER, type TEXT NOT NULL DEFAULT 'info', title TEXT NOT NULL, message TEXT NOT NULL, metadata_json TEXT NOT NULL DEFAULT '{}', created_at INTEGER NOT NULL)`,
    `CREATE TABLE IF NOT EXISTS notification_reads (user_id INTEGER NOT NULL, notification_id INTEGER NOT NULL, read_at INTEGER NOT NULL, PRIMARY KEY (user_id, notification_id))`,
    `CREATE TABLE IF NOT EXISTS announcements (id INTEGER PRIMARY KEY, title TEXT NOT NULL DEFAULT '', message TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL DEFAULT 0)`,
    `CREATE TABLE IF NOT EXISTS admin_audit_logs (id INTEGER PRIMARY KEY AUTOINCREMENT, admin_id INTEGER, admin_username TEXT NOT NULL, action TEXT NOT NULL, target_type TEXT NOT NULL, target_id TEXT NOT NULL, details_json TEXT NOT NULL DEFAULT '{}', ip_address TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL)`
  ];
  for (const sql of stmts) await db.execute(sql);

  const existingAdmin = await db.execute("SELECT id FROM admins LIMIT 1");
  if (!existingAdmin.rows.length) {
    const username = (env.ADMIN_USERNAME || "admin").trim();
    const password = env.ADMIN_PASSWORD || "ZenoAdmin_2026";
    const { salt, hash } = await hashPassword(password);
    await db.execute({
      sql: "INSERT INTO admins (username, password_hash, salt, role, is_active, created_at) VALUES (?, ?, ?, 'super_admin', 1, ?)",
      args: [username, hash, salt, Date.now()],
    });
  }

  const existingPlan = await db.execute("SELECT id FROM subscription_plans LIMIT 1");
  if (!existingPlan.rows.length) {
    const now = Date.now();
    const g = await db.execute({ sql: "INSERT INTO config_groups (name, description, is_active, created_at) VALUES ('Default Servers', 'Standard VPN nodes', 1, ?)", args: [now] });
    const p = await db.execute({ sql: "INSERT INTO subscription_plans (name, description, default_duration_days, data_limit_bytes, is_active, created_at) VALUES ('Free Pass', 'Complimentary VPN access granted by ZENO Admin', 7, 0, 1, ?)", args: [now] });
    await db.execute({ sql: "INSERT OR IGNORE INTO plan_config_groups (plan_id, group_id) VALUES (?, ?)", args: [Number(p.lastInsertRowid), Number(g.lastInsertRowid)] });
  }
  initialized = true;
}

async function syncExpiredEntitlements(db, userId = null) {
  const now = Date.now();
  if (userId) {
    await db.execute({ sql: "UPDATE user_entitlements SET status = 'expired' WHERE user_id = ? AND status = 'active' AND expires_at <= ?", args: [userId, now] });
  } else {
    await db.execute({ sql: "UPDATE user_entitlements SET status = 'expired' WHERE status = 'active' AND expires_at <= ?", args: [now] });
  }
}

async function getActiveEntitlement(db, userId) {
  await syncExpiredEntitlements(db, userId);
  const res = await db.execute({
    sql: `SELECT e.*, p.name AS plan_name, p.description AS plan_description, p.data_limit_bytes AS plan_data_limit
          FROM user_entitlements e LEFT JOIN subscription_plans p ON p.id = e.plan_id
          WHERE e.user_id = ? AND e.status = 'active' AND e.expires_at > ? ORDER BY e.expires_at DESC LIMIT 1`,
    args: [userId, Date.now()],
  });
  return res.rows[0] || null;
}

async function getUserAllowedNodes(db, userId) {
  const activeEnt = await getActiveEntitlement(db, userId);
  if (!activeEnt || !activeEnt.plan_id) return [];
  const res = await db.execute({
    sql: `SELECT DISTINCT n.id, n.name, n.protocol, n.uri, n.country_code, n.sort_order, g.name AS group_name
          FROM nodes n
          INNER JOIN config_groups g ON g.id = n.group_id AND g.is_active = 1
          INNER JOIN plan_config_groups pcg ON pcg.group_id = g.id
          WHERE pcg.plan_id = ? AND n.is_enabled = 1 ORDER BY n.sort_order ASC, n.id DESC`,
    args: [activeEnt.plan_id],
  });
  return res.rows;
}

async function syncUserLegacyColumns(db, userId) {
  const activeEnt = await getActiveEntitlement(db, userId);
  if (activeEnt) {
    await db.execute({ sql: "UPDATE users SET expires_at = ?, data_limit_bytes = ? WHERE id = ?", args: [activeEnt.expires_at, activeEnt.plan_data_limit || 0, userId] });
  } else {
    await db.execute({ sql: "UPDATE users SET expires_at = NULL WHERE id = ?", args: [userId] });
  }
}

async function writeAuditLog(db, { adminId, adminUsername, action, targetType, targetId, details = {}, ipAddress = "" }) {
  await db.execute({
    sql: "INSERT INTO admin_audit_logs (admin_id, admin_username, action, target_type, target_id, details_json, ip_address, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
    args: [adminId ?? null, adminUsername || "system", action, targetType, String(targetId), JSON.stringify(details), String(ipAddress || "").slice(0, 64), Date.now()],
  });
}

async function requireAdmin(c, allowedRoles = ["super_admin", "moderator"]) {
  await ensureSchemaAndBootstrap(c.env);
  const auth = c.req.header("authorization") || "";
  const token = auth.startsWith("Bearer ") ? auth.slice(7).trim() : "";
  const data = await verifyJwt(token, c.env.JWT_SECRET);
  if (!data) return null;
  const db = getDb(c.env);
  const res = await db.execute({ sql: "SELECT id, username, role, is_active FROM admins WHERE id = ?", args: [Number(data.sub)] });
  const admin = res.rows[0];
  if (!admin || Number(admin.is_active) !== 1 || !allowedRoles.includes(admin.role)) return null;
  return { id: Number(admin.id), username: admin.username, role: admin.role };
}

async function requireClient(c) {
  await ensureSchemaAndBootstrap(c.env);
  const auth = c.req.header("authorization") || "";
  const rawToken = auth.startsWith("Bearer ") ? auth.slice(7).trim() : "";
  if (!rawToken || rawToken.length < 24) return null;
  const tokenHash = await hashToken(rawToken);
  const db = getDb(c.env);
  const res = await db.execute({
    sql: "SELECT id, username, account_code, sub_token, is_active, expires_at, data_limit_bytes, used_bytes, created_at FROM users WHERE auth_token_hash = ?",
    args: [tokenHash],
  });
  const user = res.rows[0];
  if (!user || Number(user.is_active) !== 1) return null;
  return user;
}

// Public & Health
app.get("/api/health", async (c) => {
  await ensureSchemaAndBootstrap(c.env);
  return c.json({ status: "ok", service: "zeno-vpn-backend", runtime: "cloudflare-workers", version: "2.0.0", timestamp: Date.now() });
});

app.get("/api/announcement", async (c) => {
  await ensureSchemaAndBootstrap(c.env);
  const db = getDb(c.env);
  const res = await db.execute("SELECT title, message, updated_at FROM announcements WHERE id = 1");
  return c.json(res.rows[0] || { title: "", message: "", updated_at: 0 });
});

app.get("/api/sub/:subToken", async (c) => {
  await ensureSchemaAndBootstrap(c.env);
  const subToken = String(c.req.param("subToken") || "").trim();
  if (!subToken) return c.text("Invalid token", 400);
  const db = getDb(c.env);
  const uRes = await db.execute({ sql: "SELECT id, is_active FROM users WHERE sub_token = ?", args: [subToken] });
  const user = uRes.rows[0];
  if (!user || Number(user.is_active) !== 1) return c.text("Subscription inactive", 403);
  const nodes = await getUserAllowedNodes(db, Number(user.id));
  await db.execute({ sql: "UPDATE users SET last_fetched_at = ?, last_ip = ? WHERE id = ?", args: [Date.now(), getClientIp(c), Number(user.id)] });
  const rawLines = nodes.map((n) => n.uri).join("\n");
  return c.text(btoa(unescape(encodeURIComponent(rawLines))));
});

// Client Endpoints
app.post("/api/client/register", async (c) => {
  await ensureSchemaAndBootstrap(c.env);
  const db = getDb(c.env);
  const body = await c.req.json().catch(() => ({}));
  const rawName = typeof body.username === "string" ? body.username.trim() : "";
  const deviceLabel = typeof body.deviceLabel === "string" ? body.deviceLabel.trim().slice(0, 80) : "";
  let username = rawName.replace(/[^a-zA-Z0-9_.-]/g, "").slice(0, 28);
  if (username.length < 3) username = "zeno_" + randomHex(3);
  const ex = await db.execute({ sql: "SELECT id FROM users WHERE username = ?", args: [username] });
  if (ex.rows.length) username = `${username.slice(0, 22)}_${randomInt(100, 999)}`;

  const accountCode = generateAccountCode();
  const subToken = randomHex(24);
  const clientToken = randomHex(32);
  const tokenHash = await hashToken(clientToken);
  const now = Date.now();
  const info = await db.execute({
    sql: "INSERT INTO users (username, account_code, sub_token, auth_token_hash, device_label, last_ip, is_active, created_at) VALUES (?, ?, ?, ?, ?, ?, 1, ?)",
    args: [username, accountCode, subToken, tokenHash, deviceLabel, getClientIp(c), now],
  });
  const userId = Number(info.lastInsertRowid);
  await db.execute({
    sql: "INSERT INTO notifications (user_id, type, title, message, metadata_json, created_at) VALUES (?, 'welcome', ?, ?, ?, ?)",
    args: [userId, "Welcome to ZENO VPN", `Your Account ID is ${accountCode}. Share this ID with the admin to receive a free VPN subscription.`, JSON.stringify({ accountCode }), now],
  });
  return c.json({ clientToken, recoveryKey: subToken, profile: { id: userId, username, accountCode, isActive: true, createdAt: now } }, 201);
});

app.post("/api/client/recover", async (c) => {
  await ensureSchemaAndBootstrap(c.env);
  const db = getDb(c.env);
  const body = await c.req.json().catch(() => ({}));
  const accountCode = String(body.accountCode || "").trim().toUpperCase();
  const recoveryKey = String(body.recoveryKey || "").trim();
  const deviceLabel = typeof body.deviceLabel === "string" ? body.deviceLabel.trim().slice(0, 80) : "";
  if (!accountCode || !recoveryKey) return c.json({ error: "Account ID and Recovery Key are required" }, 400);

  const res = await db.execute({ sql: "SELECT id, username, account_code, sub_token, is_active, created_at FROM users WHERE account_code = ?", args: [accountCode] });
  const user = res.rows[0];
  if (!user || user.sub_token !== recoveryKey) return c.json({ error: "Invalid Account ID or Recovery Key" }, 401);
  if (Number(user.is_active) !== 1) return c.json({ error: "Account is disabled" }, 403);

  const newClientToken = randomHex(32);
  await db.execute({
    sql: "UPDATE users SET auth_token_hash = ?, device_label = ?, last_ip = ? WHERE id = ?",
    args: [await hashToken(newClientToken), deviceLabel, getClientIp(c), Number(user.id)],
  });
  return c.json({
    clientToken: newClientToken,
    recoveryKey: user.sub_token,
    profile: { id: Number(user.id), username: user.username, accountCode: user.account_code, isActive: true, createdAt: Number(user.created_at) },
  });
});

app.get("/api/client/me", async (c) => {
  const user = await requireClient(c);
  if (!user) return c.json({ error: "Client authentication required" }, 401);
  const db = getDb(c.env);
  const uid = Number(user.id);
  await db.execute({ sql: "UPDATE users SET last_fetched_at = ?, last_ip = ? WHERE id = ?", args: [Date.now(), getClientIp(c), uid] });
  const activeEntitlement = await getActiveEntitlement(db, uid);
  const hRes = await db.execute({
    sql: `SELECT e.id, e.status, e.starts_at, e.expires_at, e.grant_reason, e.revoked_at, e.revoked_reason, e.created_at, p.name AS plan_name, p.description AS plan_description
          FROM user_entitlements e LEFT JOIN subscription_plans p ON p.id = e.plan_id WHERE e.user_id = ? ORDER BY e.created_at DESC LIMIT 25`,
    args: [uid],
  });
  const uRes = await db.execute({
    sql: `SELECT COUNT(*) AS c FROM notifications n LEFT JOIN notification_reads nr ON nr.notification_id = n.id AND nr.user_id = ?
          WHERE (n.user_id = ? OR n.user_id IS NULL) AND nr.notification_id IS NULL`,
    args: [uid, uid],
  });
  return c.json({
    profile: { id: uid, username: user.username, accountCode: user.account_code, recoveryKey: user.sub_token, isActive: Number(user.is_active) === 1, createdAt: Number(user.created_at) },
    subscription: activeEntitlement
      ? {
          hasActiveSubscription: true,
          entitlementId: Number(activeEntitlement.id),
          planId: activeEntitlement.plan_id,
          planName: activeEntitlement.plan_name || "ZENO Pass",
          planDescription: activeEntitlement.plan_description || "",
          status: activeEntitlement.status,
          startsAt: Number(activeEntitlement.starts_at),
          expiresAt: Number(activeEntitlement.expires_at),
          grantReason: activeEntitlement.grant_reason,
        }
      : { hasActiveSubscription: false, status: "none", expiresAt: null },
    history: hRes.rows,
    unreadNotifications: Number(uRes.rows[0]?.c || 0),
    serverTimestamp: Date.now(),
  });
});

app.get("/api/client/configs", async (c) => {
  const user = await requireClient(c);
  if (!user) return c.json({ error: "Client authentication required" }, 401);
  const db = getDb(c.env);
  const uid = Number(user.id);
  const activeEntitlement = await getActiveEntitlement(db, uid);
  if (!activeEntitlement) {
    return c.json({ hasActiveSubscription: false, configs: [], message: "No active subscription. Request a free subscription from the ZENO admin." });
  }
  const nodes = await getUserAllowedNodes(db, uid);
  return c.json({
    hasActiveSubscription: true,
    planName: activeEntitlement.plan_name || "ZENO Pass",
    expiresAt: Number(activeEntitlement.expires_at),
    configs: nodes.map((n) => ({ id: Number(n.id), name: n.name, protocol: n.protocol, uri: n.uri, countryCode: n.country_code, groupName: n.group_name })),
  });
});

app.get("/api/client/notifications", async (c) => {
  const user = await requireClient(c);
  if (!user) return c.json({ error: "Client authentication required" }, 401);
  const db = getDb(c.env);
  const uid = Number(user.id);
  const res = await db.execute({
    sql: `SELECT n.id, n.type, n.title, n.message, n.created_at, CASE WHEN nr.notification_id IS NOT NULL THEN 1 ELSE 0 END AS is_read
          FROM notifications n LEFT JOIN notification_reads nr ON nr.notification_id = n.id AND nr.user_id = ?
          WHERE n.user_id = ? OR n.user_id IS NULL ORDER BY n.created_at DESC LIMIT 50`,
    args: [uid, uid],
  });
  return c.json({ notifications: res.rows.map((r) => ({ id: Number(r.id), type: r.type, title: r.title, message: r.message, isRead: Number(r.is_read) === 1, createdAt: Number(r.created_at) })) });
});

app.post("/api/client/notifications/:id/read", async (c) => {
  const user = await requireClient(c);
  if (!user) return c.json({ error: "Client authentication required" }, 401);
  const db = getDb(c.env);
  const notifId = Number(c.req.param("id"));
  await db.execute({ sql: "INSERT OR IGNORE INTO notification_reads (user_id, notification_id, read_at) VALUES (?, ?, ?)", args: [Number(user.id), notifId, Date.now()] });
  return c.json({ read: true });
});

app.post("/api/client/notifications/read-all", async (c) => {
  const user = await requireClient(c);
  if (!user) return c.json({ error: "Client authentication required" }, 401);
  const db = getDb(c.env);
  const uid = Number(user.id);
  const unread = await db.execute({
    sql: `SELECT n.id FROM notifications n LEFT JOIN notification_reads nr ON nr.notification_id = n.id AND nr.user_id = ?
          WHERE (n.user_id = ? OR n.user_id IS NULL) AND nr.notification_id IS NULL`,
    args: [uid, uid],
  });
  const now = Date.now();
  for (const row of unread.rows) {
    await db.execute({ sql: "INSERT OR IGNORE INTO notification_reads (user_id, notification_id, read_at) VALUES (?, ?, ?)", args: [uid, Number(row.id), now] });
  }
  return c.json({ markedRead: unread.rows.length });
});

// Admin Auth
app.post("/api/admin/login", async (c) => {
  await ensureSchemaAndBootstrap(c.env);
  const db = getDb(c.env);
  const { username, password } = await c.req.json().catch(() => ({}));
  if (typeof username !== "string" || typeof password !== "string") return c.json({ error: "Username and password are required" }, 400);
  const res = await db.execute({ sql: "SELECT id, username, password_hash, salt, role, is_active FROM admins WHERE username = ?", args: [username.trim()] });
  const admin = res.rows[0];
  if (!admin || !(await verifyPassword(password, admin.salt, admin.password_hash))) return c.json({ error: "Invalid credentials" }, 401);
  if (Number(admin.is_active) !== 1) return c.json({ error: "Admin account is disabled" }, 403);
  await db.execute({ sql: "UPDATE admins SET last_login_at = ? WHERE id = ?", args: [Date.now(), Number(admin.id)] });
  await writeAuditLog(db, { adminId: Number(admin.id), adminUsername: admin.username, action: "ADMIN_LOGIN", targetType: "admin", targetId: admin.id, ipAddress: getClientIp(c) });
  return c.json({
    token: await signJwt({ sub: Number(admin.id), username: admin.username, role: admin.role }, c.env.JWT_SECRET),
    admin: { id: Number(admin.id), username: admin.username, role: admin.role },
  });
});

app.get("/api/admin/me", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  return c.json({ admin });
});

app.post("/api/admin/change-password", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const { currentPassword, newPassword } = await c.req.json().catch(() => ({}));
  if (typeof currentPassword !== "string" || typeof newPassword !== "string" || newPassword.length < 8) {
    return c.json({ error: "New password must be at least 8 characters" }, 400);
  }
  const db = getDb(c.env);
  const res = await db.execute({ sql: "SELECT id, username, password_hash, salt FROM admins WHERE id = ?", args: [admin.id] });
  const row = res.rows[0];
  if (!row || !(await verifyPassword(currentPassword, row.salt, row.password_hash))) return c.json({ error: "Current password is incorrect" }, 401);
  const { salt, hash } = await hashPassword(newPassword);
  await db.execute({ sql: "UPDATE admins SET password_hash = ?, salt = ? WHERE id = ?", args: [hash, salt, admin.id] });
  await writeAuditLog(db, { adminId: admin.id, adminUsername: admin.username, action: "CHANGE_PASSWORD", targetType: "admin", targetId: admin.id, ipAddress: getClientIp(c) });
  return c.json({ updated: true });
});

// Admin Dashboard & Audit Logs
app.get("/api/admin/dashboard", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const db = getDb(c.env);
  await syncExpiredEntitlements(db);
  const now = Date.now();
  const [uAll, uAct, eAct, pAll, gAll, nAll, nEn, logs] = await Promise.all([
    db.execute("SELECT COUNT(*) AS c FROM users"),
    db.execute("SELECT COUNT(*) AS c FROM users WHERE is_active = 1"),
    db.execute({ sql: "SELECT COUNT(DISTINCT user_id) AS c FROM user_entitlements WHERE status = 'active' AND expires_at > ?", args: [now] }),
    db.execute("SELECT COUNT(*) AS c FROM subscription_plans WHERE is_active = 1"),
    db.execute("SELECT COUNT(*) AS c FROM config_groups WHERE is_active = 1"),
    db.execute("SELECT COUNT(*) AS c FROM nodes"),
    db.execute("SELECT COUNT(*) AS c FROM nodes WHERE is_enabled = 1"),
    db.execute("SELECT * FROM admin_audit_logs ORDER BY created_at DESC LIMIT 15"),
  ]);
  return c.json({
    stats: {
      totalUsers: Number(uAll.rows[0]?.c || 0),
      activeUsers: Number(uAct.rows[0]?.c || 0),
      activeSubscriptions: Number(eAct.rows[0]?.c || 0),
      totalPlans: Number(pAll.rows[0]?.c || 0),
      totalGroups: Number(gAll.rows[0]?.c || 0),
      totalNodes: Number(nAll.rows[0]?.c || 0),
      enabledNodes: Number(nEn.rows[0]?.c || 0),
    },
    recentActivity: logs.rows.map((r) => ({ ...r, details: JSON.parse(r.details_json || "{}") })),
  });
});

app.get("/api/admin/audit-logs", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const limit = Math.min(Number(c.req.query("limit")) || 50, 200);
  const db = getDb(c.env);
  const logs = await db.execute({ sql: "SELECT * FROM admin_audit_logs ORDER BY created_at DESC LIMIT ?", args: [limit] });
  return c.json({ logs: logs.rows.map((r) => ({ ...r, details: JSON.parse(r.details_json || "{}") })) });
});

// Admin Users & Entitlements
app.get("/api/admin/users", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const db = getDb(c.env);
  await syncExpiredEntitlements(db);
  const q = String(c.req.query("q") || "").trim();
  const now = Date.now();
  const res = q
    ? await db.execute({
        sql: `SELECT u.id, u.username, u.account_code, u.sub_token, u.device_label, u.last_ip, u.is_active, u.expires_at, u.last_fetched_at, u.created_at,
              e.id AS active_entitlement_id, e.expires_at AS ent_expires_at, p.name AS active_plan_name
              FROM users u LEFT JOIN user_entitlements e ON e.id = (SELECT id FROM user_entitlements WHERE user_id = u.id AND status = 'active' AND expires_at > ? ORDER BY expires_at DESC LIMIT 1)
              LEFT JOIN subscription_plans p ON p.id = e.plan_id
              WHERE u.username LIKE ? OR u.account_code LIKE ? OR CAST(u.id AS TEXT) = ? ORDER BY u.id DESC LIMIT 100`,
        args: [now, `%${q}%`, `%${q}%`, q],
      })
    : await db.execute({
        sql: `SELECT u.id, u.username, u.account_code, u.sub_token, u.device_label, u.last_ip, u.is_active, u.expires_at, u.last_fetched_at, u.created_at,
              e.id AS active_entitlement_id, e.expires_at AS ent_expires_at, p.name AS active_plan_name
              FROM users u LEFT JOIN user_entitlements e ON e.id = (SELECT id FROM user_entitlements WHERE user_id = u.id AND status = 'active' AND expires_at > ? ORDER BY expires_at DESC LIMIT 1)
              LEFT JOIN subscription_plans p ON p.id = e.plan_id ORDER BY u.id DESC LIMIT 100`,
        args: [now],
      });
  return c.json({ users: res.rows });
});

app.get("/api/admin/users/:id", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const id = Number(c.req.param("id"));
  const db = getDb(c.env);
  await syncExpiredEntitlements(db, id);
  const uRes = await db.execute({ sql: "SELECT id, username, account_code, sub_token, device_label, last_ip, is_active, expires_at, last_fetched_at, created_at FROM users WHERE id = ?", args: [id] });
  if (!uRes.rows.length) return c.json({ error: "User not found" }, 404);
  const activeEntitlement = await getActiveEntitlement(db, id);
  const eRes = await db.execute({
    sql: "SELECT e.*, p.name AS plan_name FROM user_entitlements e LEFT JOIN subscription_plans p ON p.id = e.plan_id WHERE e.user_id = ? ORDER BY e.created_at DESC",
    args: [id],
  });
  return c.json({ user: uRes.rows[0], activeEntitlement: activeEntitlement || null, entitlements: eRes.rows });
});

app.post("/api/admin/users", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const { username, planId, durationDays, reason } = await c.req.json().catch(() => ({}));
  if (typeof username !== "string" || username.trim().length < 2) return c.json({ error: "Username must be at least 2 characters" }, 400);
  const db = getDb(c.env);
  const accountCode = generateAccountCode();
  const subToken = randomHex(24);
  const now = Date.now();
  try {
    const info = await db.execute({
      sql: "INSERT INTO users (username, account_code, sub_token, is_active, created_at) VALUES (?, ?, ?, 1, ?)",
      args: [username.trim(), accountCode, subToken, now],
    });
    const userId = Number(info.lastInsertRowid);
    if (Number(durationDays) > 0) {
      const pRes = await db.execute("SELECT id FROM subscription_plans WHERE is_active = 1 LIMIT 1");
      const selectedPlanId = Number(planId) || Number(pRes.rows[0]?.id) || null;
      const expiresAt = now + Number(durationDays) * 86400 * 1000;
      await db.execute({
        sql: "INSERT INTO user_entitlements (user_id, plan_id, status, starts_at, expires_at, granted_by_admin_id, grant_reason, created_at) VALUES (?, ?, 'active', ?, ?, ?, ?, ?)",
        args: [userId, selectedPlanId, now, expiresAt, admin.id, String(reason || "Initial free grant").trim(), now],
      });
      await syncUserLegacyColumns(db, userId);
    }
    await writeAuditLog(db, { adminId: admin.id, adminUsername: admin.username, action: "CREATE_USER", targetType: "user", targetId: userId, details: { username: username.trim(), accountCode, durationDays: Number(durationDays) || 0 }, ipAddress: getClientIp(c) });
    const created = await db.execute({ sql: "SELECT * FROM users WHERE id = ?", args: [userId] });
    return c.json({ user: created.rows[0] }, 201);
  } catch (err) {
    return c.json({ error: String(err.message).includes("UNIQUE") ? "Username already exists" : "Failed to create user" }, 409);
  }
});

app.patch("/api/admin/users/:id", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const id = Number(c.req.param("id"));
  const db = getDb(c.env);
  const ex = await db.execute({ sql: "SELECT * FROM users WHERE id = ?", args: [id] });
  if (!ex.rows.length) return c.json({ error: "User not found" }, 404);
  const existing = ex.rows[0];
  const body = await c.req.json().catch(() => ({}));
  const activeVal = body.is_active !== undefined ? (body.is_active ? 1 : 0) : Number(existing.is_active);
  await db.execute({ sql: "UPDATE users SET is_active = ? WHERE id = ?", args: [activeVal, id] });
  await writeAuditLog(db, { adminId: admin.id, adminUsername: admin.username, action: activeVal === 1 ? "ENABLE_USER" : "DISABLE_USER", targetType: "user", targetId: id, details: { username: existing.username, accountCode: existing.account_code }, ipAddress: getClientIp(c) });
  const updated = await db.execute({ sql: "SELECT * FROM users WHERE id = ?", args: [id] });
  return c.json({ user: updated.rows[0] });
});

app.delete("/api/admin/users/:id", async (c) => {
  const admin = await requireAdmin(c, ["super_admin"]);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const id = Number(c.req.param("id"));
  const db = getDb(c.env);
  const ex = await db.execute({ sql: "SELECT username, account_code FROM users WHERE id = ?", args: [id] });
  if (!ex.rows.length) return c.json({ error: "User not found" }, 404);
  await db.execute({ sql: "DELETE FROM users WHERE id = ?", args: [id] });
  await writeAuditLog(db, { adminId: admin.id, adminUsername: admin.username, action: "DELETE_USER", targetType: "user", targetId: id, details: ex.rows[0], ipAddress: getClientIp(c) });
  return c.json({ deleted: true });
});

// Grant / Extend / Revoke Subscriptions
app.post("/api/admin/users/:id/grant", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const userId = Number(c.req.param("id"));
  const { planId, durationDays, reason } = await c.req.json().catch(() => ({}));
  const days = Number(durationDays);
  if (!days || days <= 0) return c.json({ error: "durationDays must be greater than 0" }, 400);
  const db = getDb(c.env);
  const uRes = await db.execute({ sql: "SELECT id, username, account_code FROM users WHERE id = ?", args: [userId] });
  if (!uRes.rows.length) return c.json({ error: "User not found" }, 404);

  const pRes = await db.execute("SELECT id, name FROM subscription_plans WHERE is_active = 1 LIMIT 1");
  const selectedPlanId = Number(planId) || Number(pRes.rows[0]?.id) || null;
  const now = Date.now();
  const activeEnt = await getActiveEntitlement(db, userId);
  const baseTime = activeEnt && Number(activeEnt.expires_at) > now ? Number(activeEnt.expires_at) : now;
  const expiresAt = baseTime + days * 86400 * 1000;

  if (activeEnt) {
    await db.execute({ sql: "UPDATE user_entitlements SET status = 'superseded' WHERE id = ?", args: [Number(activeEnt.id)] });
  }
  await db.execute({
    sql: "INSERT INTO user_entitlements (user_id, plan_id, status, starts_at, expires_at, granted_by_admin_id, grant_reason, created_at) VALUES (?, ?, 'active', ?, ?, ?, ?, ?)",
    args: [userId, selectedPlanId, now, expiresAt, admin.id, String(reason || "Granted by admin").trim(), now],
  });
  await syncUserLegacyColumns(db, userId);
  await db.execute({
    sql: "INSERT INTO notifications (user_id, type, title, message, metadata_json, created_at) VALUES (?, 'subscription_granted', ?, ?, ?, ?)",
    args: [userId, "Free VPN Subscription Activated", `You have been granted ${days} day(s) of ZENO VPN access.`, JSON.stringify({ days, expiresAt }), now],
  });
  await writeAuditLog(db, { adminId: admin.id, adminUsername: admin.username, action: "GRANT_SUBSCRIPTION", targetType: "user", targetId: userId, details: { days, planId: selectedPlanId, expiresAt }, ipAddress: getClientIp(c) });
  return c.json({ granted: true, expiresAt });
});

app.post("/api/admin/users/:id/revoke", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const userId = Number(c.req.param("id"));
  const { reason } = await c.req.json().catch(() => ({}));
  const db = getDb(c.env);
  const now = Date.now();
  await db.execute({
    sql: "UPDATE user_entitlements SET status = 'revoked', revoked_at = ?, revoked_reason = ? WHERE user_id = ? AND status = 'active'",
    args: [now, String(reason || "Revoked by admin").trim(), userId],
  });
  await syncUserLegacyColumns(db, userId);
  await writeAuditLog(db, { adminId: admin.id, adminUsername: admin.username, action: "REVOKE_SUBSCRIPTION", targetType: "user", targetId: userId, details: { reason }, ipAddress: getClientIp(c) });
  return c.json({ revoked: true });
});

// Admin Plans, Groups, Nodes & Announcements
app.get("/api/admin/plans", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const db = getDb(c.env);
  const plans = await db.execute("SELECT * FROM subscription_plans ORDER BY id ASC");
  const links = await db.execute("SELECT plan_id, group_id FROM plan_config_groups");
  const byPlan = {};
  for (const r of links.rows) {
    const pid = Number(r.plan_id);
    byPlan[pid] = byPlan[pid] || [];
    byPlan[pid].push(Number(r.group_id));
  }
  return c.json({ plans: plans.rows.map((p) => ({ ...p, group_ids: byPlan[Number(p.id)] || [] })) });
});

app.post("/api/admin/plans", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const { name, description, defaultDurationDays, groupIds } = await c.req.json().catch(() => ({}));
  if (typeof name !== "string" || !name.trim()) return c.json({ error: "Plan name is required" }, 400);
  const db = getDb(c.env);
  const now = Date.now();
  const info = await db.execute({
    sql: "INSERT INTO subscription_plans (name, description, default_duration_days, data_limit_bytes, is_active, created_at) VALUES (?, ?, ?, 0, 1, ?)",
    args: [name.trim(), String(description || "").trim(), Number(defaultDurationDays) || 30, now],
  });
  const planId = Number(info.lastInsertRowid);
  if (Array.isArray(groupIds)) {
    for (const gid of groupIds) {
      await db.execute({ sql: "INSERT OR IGNORE INTO plan_config_groups (plan_id, group_id) VALUES (?, ?)", args: [planId, Number(gid)] });
    }
  }
  return c.json({ id: planId }, 201);
});

app.patch("/api/admin/plans/:id", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const id = Number(c.req.param("id"));
  const { name, description, defaultDurationDays, is_active, groupIds } = await c.req.json().catch(() => ({}));
  const db = getDb(c.env);
  const ex = await db.execute({ sql: "SELECT * FROM subscription_plans WHERE id = ?", args: [id] });
  if (!ex.rows.length) return c.json({ error: "Plan not found" }, 404);
  const cur = ex.rows[0];
  await db.execute({
    sql: "UPDATE subscription_plans SET name = ?, description = ?, default_duration_days = ?, is_active = ? WHERE id = ?",
    args: [
      typeof name === "string" && name.trim() ? name.trim() : cur.name,
      typeof description === "string" ? description.trim() : cur.description,
      Number(defaultDurationDays) > 0 ? Number(defaultDurationDays) : Number(cur.default_duration_days),
      is_active !== undefined ? (is_active ? 1 : 0) : Number(cur.is_active),
      id,
    ],
  });
  if (Array.isArray(groupIds)) {
    await db.execute({ sql: "DELETE FROM plan_config_groups WHERE plan_id = ?", args: [id] });
    for (const gid of groupIds) {
      await db.execute({ sql: "INSERT OR IGNORE INTO plan_config_groups (plan_id, group_id) VALUES (?, ?)", args: [id, Number(gid)] });
    }
  }
  return c.json({ updated: true });
});

app.get("/api/admin/groups", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const db = getDb(c.env);
  const groups = await db.execute("SELECT g.*, (SELECT COUNT(*) FROM nodes n WHERE n.group_id = g.id) AS node_count FROM config_groups g ORDER BY g.id ASC");
  return c.json({ groups: groups.rows });
});

app.post("/api/admin/groups", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const { name, description } = await c.req.json().catch(() => ({}));
  if (typeof name !== "string" || !name.trim()) return c.json({ error: "Group name is required" }, 400);
  const db = getDb(c.env);
  const info = await db.execute({ sql: "INSERT INTO config_groups (name, description, is_active, created_at) VALUES (?, ?, 1, ?)", args: [name.trim(), String(description || "").trim(), Date.now()] });
  return c.json({ id: Number(info.lastInsertRowid) }, 201);
});

app.delete("/api/admin/groups/:id", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const id = Number(c.req.param("id"));
  const db = getDb(c.env);
  await db.execute({ sql: "DELETE FROM config_groups WHERE id = ?", args: [id] });
  return c.json({ deleted: true });
});

app.get("/api/admin/nodes", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const db = getDb(c.env);
  const nodes = await db.execute("SELECT n.*, g.name AS group_name FROM nodes n LEFT JOIN config_groups g ON g.id = n.group_id ORDER BY n.sort_order ASC, n.id DESC");
  return c.json({ nodes: nodes.rows });
});

app.post("/api/admin/nodes", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const { name, uri, groupId, countryCode } = await c.req.json().catch(() => ({}));
  if (typeof uri !== "string" || uri.trim().length < 10) return c.json({ error: "Valid proxy URI (vless://, vmess://, trojan://, ss://) is required" }, 400);
  const db = getDb(c.env);
  const cleanUri = uri.trim();
  const scheme = cleanUri.split("://")[0]?.toUpperCase() || "CUSTOM";
  const cleanName = typeof name === "string" && name.trim() ? name.trim().slice(0, 80) : `${scheme} Node`;
  const cleanCountry = typeof countryCode === "string" && countryCode.trim() ? countryCode.trim().toUpperCase().slice(0, 4) : "UN";
  const gRes = await db.execute("SELECT id FROM config_groups WHERE is_active = 1 ORDER BY id ASC LIMIT 1");
  const defaultGroup = Number(groupId) || Number(gRes.rows[0]?.id) || null;
  const now = Date.now();
  const info = await db.execute({
    sql: "INSERT INTO nodes (name, protocol, uri, group_id, country_code, is_enabled, updated_at, created_at) VALUES (?, ?, ?, ?, ?, 1, ?, ?)",
    args: [cleanName, scheme, cleanUri, defaultGroup, cleanCountry, now, now],
  });
  await writeAuditLog(db, { adminId: admin.id, adminUsername: admin.username, action: "CREATE_NODE", targetType: "node", targetId: Number(info.lastInsertRowid), details: { name: cleanName, protocol: scheme, groupId: defaultGroup }, ipAddress: getClientIp(c) });
  const created = await db.execute({ sql: "SELECT * FROM nodes WHERE id = ?", args: [Number(info.lastInsertRowid)] });
  return c.json({ node: created.rows[0] }, 201);
});

app.patch("/api/admin/nodes/:id", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const id = Number(c.req.param("id"));
  const db = getDb(c.env);
  const ex = await db.execute({ sql: "SELECT * FROM nodes WHERE id = ?", args: [id] });
  if (!ex.rows.length) return c.json({ error: "Node not found" }, 404);
  const existing = ex.rows[0];
  const body = await c.req.json().catch(() => ({}));
  const nextEnabled = body.is_enabled !== undefined ? (body.is_enabled ? 1 : 0) : Number(existing.is_enabled);
  const nextName = typeof body.name === "string" && body.name.trim() ? body.name.trim().slice(0, 80) : existing.name;
  const nextUri = typeof body.uri === "string" && body.uri.trim().length >= 10 ? body.uri.trim() : existing.uri;
  const nextGroupId = body.group_id !== undefined ? Number(body.group_id) || null : existing.group_id;
  await db.execute({ sql: "UPDATE nodes SET name = ?, uri = ?, group_id = ?, is_enabled = ?, updated_at = ? WHERE id = ?", args: [nextName, nextUri, nextGroupId, nextEnabled, Date.now(), id] });
  const updated = await db.execute({ sql: "SELECT * FROM nodes WHERE id = ?", args: [id] });
  return c.json({ node: updated.rows[0] });
});

app.delete("/api/admin/nodes/:id", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const id = Number(c.req.param("id"));
  const db = getDb(c.env);
  await db.execute({ sql: "DELETE FROM nodes WHERE id = ?", args: [id] });
  return c.json({ deleted: true });
});

app.post("/api/admin/announcement", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const { title, message } = await c.req.json().catch(() => ({}));
  const db = getDb(c.env);
  const now = Date.now();
  await db.execute({
    sql: "INSERT INTO announcements (id, title, message, updated_at) VALUES (1, ?, ?, ?) ON CONFLICT(id) DO UPDATE SET title = excluded.title, message = excluded.message, updated_at = excluded.updated_at",
    args: [String(title || "").trim(), String(message || "").trim(), now],
  });
  return c.json({ updated: true, updated_at: now });
});

app.post("/api/admin/notifications/broadcast", async (c) => {
  const admin = await requireAdmin(c);
  if (!admin) return c.json({ error: "Unauthorized" }, 401);
  const { title, message, userId } = await c.req.json().catch(() => ({}));
  if (!title || !message) return c.json({ error: "Title and message are required" }, 400);
  const db = getDb(c.env);
  await db.execute({
    sql: "INSERT INTO notifications (user_id, type, title, message, metadata_json, created_at) VALUES (?, 'admin_notice', ?, ?, '{}', ?)",
    args: [userId ? Number(userId) : null, String(title).trim(), String(message).trim(), Date.now()],
  });
  return c.json({ sent: true });
});

// Serve Admin Panel static files for /admin and fallback
app.all("*", async (c) => {
  const url = new URL(c.req.url);
  if (url.pathname === "/admin" || url.pathname === "/admin/") {
    return c.env.ASSETS.fetch(new Request(new URL("/index.html", url.origin), c.req.raw));
  }
  if (url.pathname.startsWith("/admin/")) {
    const stripped = url.pathname.replace(/^\/admin/, "") || "/index.html";
    return c.env.ASSETS.fetch(new Request(new URL(stripped, url.origin), c.req.raw));
  }
  return c.json({ error: "Not found" }, 404);
});

export default app;
