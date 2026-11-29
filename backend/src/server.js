import "dotenv/config";
import express from "express";
import cors from "cors";
import helmet from "helmet";
import rateLimit from "express-rate-limit";
import crypto from "node:crypto";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  db,
  generateAccountCode,
  hashToken,
  syncExpiredEntitlements,
  writeAuditLog
} from "./db.js";
import {
  ensureBootstrapAdmin,
  hashPassword,
  verifyPassword,
  signAdminToken,
  requireAdmin,
  requireClient
} from "./auth.js";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const adminPanelDir = path.resolve(__dirname, "../../admin-panel");

const PORT = Number(process.env.PORT || 8080);
const JWT_SECRET = process.env.JWT_SECRET;
if (!JWT_SECRET || JWT_SECRET.length < 32) {
  console.error("FATAL: JWT_SECRET must be set and at least 32 characters long.");
  process.exit(1);
}

ensureBootstrapAdmin();
syncExpiredEntitlements();

const app = express();
app.set("trust proxy", 1);
app.use(helmet({ contentSecurityPolicy: false }));
app.use(cors({ origin: process.env.CORS_ORIGIN || "*" }));
app.use(express.json({ limit: "256kb" }));
app.use("/admin", express.static(adminPanelDir));

const authLimiter = rateLimit({
  windowMs: 15 * 60 * 1000,
  max: 25,
  standardHeaders: true,
  legacyHeaders: false,
  message: { error: "Too many authentication attempts. Try again later." }
});

const clientLimiter = rateLimit({
  windowMs: 60 * 1000,
  max: 90,
  standardHeaders: true,
  legacyHeaders: false
});

function getClientIp(req) {
  const fwd = req.headers["x-forwarded-for"];
  if (typeof fwd === "string" && fwd.length > 0) return fwd.split(",")[0].trim();
  return req.socket?.remoteAddress || "";
}

function getActiveEntitlementForUser(userId) {
  syncExpiredEntitlements(userId);
  const now = Date.now();
  return db
    .prepare(
      `SELECT e.*, p.name AS plan_name, p.description AS plan_description, p.data_limit_bytes AS plan_data_limit
       FROM user_entitlements e
       LEFT JOIN subscription_plans p ON p.id = e.plan_id
       WHERE e.user_id = ? AND e.status = 'active' AND e.expires_at > ?
       ORDER BY e.expires_at DESC
       LIMIT 1`
    )
    .get(userId, now);
}

function getUserAllowedNodes(userId) {
  const activeEnt = getActiveEntitlementForUser(userId);
  if (!activeEnt || !activeEnt.plan_id) return [];

  return db
    .prepare(
      `SELECT DISTINCT n.id, n.name, n.protocol, n.uri, n.country_code, n.sort_order, g.name AS group_name
       FROM nodes n
       INNER JOIN config_groups g ON g.id = n.group_id AND g.is_active = 1
       INNER JOIN plan_config_groups pcg ON pcg.group_id = g.id
       WHERE pcg.plan_id = ? AND n.is_enabled = 1
       ORDER BY n.sort_order ASC, n.id DESC`
    )
    .all(activeEnt.plan_id);
}

function syncUserLegacyColumns(userId) {
  const activeEnt = getActiveEntitlementForUser(userId);
  if (activeEnt) {
    db.prepare("UPDATE users SET expires_at = ?, data_limit_bytes = ? WHERE id = ?").run(
      activeEnt.expires_at,
      activeEnt.plan_data_limit || 0,
      userId
    );
  } else {
    db.prepare("UPDATE users SET expires_at = NULL WHERE id = ?").run(userId);
  }
}

// ============================================================================
// PUBLIC & HEALTH ENDPOINTS
// ============================================================================

app.get("/api/health", (_req, res) => {
  res.json({ status: "ok", service: "zeno-vpn-backend", version: "1.1.0", timestamp: Date.now() });
});

app.get("/api/announcement", (_req, res) => {
  const row = db.prepare("SELECT title, message, updated_at FROM announcements WHERE id = 1").get();
  res.json(row || { title: "", message: "", updated_at: 0 });
});

// Legacy Base64 subscription link (now strictly enforced by active entitlement)
app.get("/api/sub/:subToken", clientLimiter, (req, res) => {
  const subToken = String(req.params.subToken || "").trim();
  if (!subToken) return res.status(400).send("Invalid token");

  const user = db.prepare("SELECT id, is_active FROM users WHERE sub_token = ?").get(subToken);
  if (!user || user.is_active !== 1) return res.status(403).send("Subscription inactive");

  const nodes = getUserAllowedNodes(user.id);
  db.prepare("UPDATE users SET last_fetched_at = ?, last_ip = ? WHERE id = ?").run(
    Date.now(),
    getClientIp(req),
    user.id
  );

  const rawLines = nodes.map((n) => n.uri).join("\n");
  res.setHeader("Content-Type", "text/plain; charset=utf-8");
  res.send(Buffer.from(rawLines, "utf8").toString("base64"));
});

// ============================================================================
// ANDROID CLIENT ENDPOINTS (Device-Independent Account + Entitlements)
// ============================================================================

app.post("/api/client/register", authLimiter, (req, res) => {
  const rawName = typeof req.body?.username === "string" ? req.body.username.trim() : "";
  const deviceLabel = typeof req.body?.deviceLabel === "string" ? req.body.deviceLabel.trim().slice(0, 80) : "";

  let username = rawName.replace(/[^a-zA-Z0-9_.-]/g, "").slice(0, 28);
  if (username.length < 3) {
    username = "zeno_" + crypto.randomBytes(3).toString("hex");
  }

  // Ensure uniqueness if chosen username already exists
  const exists = db.prepare("SELECT id FROM users WHERE username = ?").get(username);
  if (exists) {
    username = `${username.slice(0, 22)}_${crypto.randomInt(100, 999)}`;
  }

  const accountCode = generateAccountCode();
  const subToken = crypto.randomBytes(24).toString("hex");
  const clientToken = crypto.randomBytes(32).toString("hex");
  const tokenHash = hashToken(clientToken);
  const now = Date.now();

  const info = db
    .prepare(
      `INSERT INTO users (username, account_code, sub_token, auth_token_hash, device_label, last_ip, is_active, created_at)
       VALUES (?, ?, ?, ?, ?, ?, 1, ?)`
    )
    .run(username, accountCode, subToken, tokenHash, deviceLabel, getClientIp(req), now);

  // Welcome notification
  db.prepare(
    `INSERT INTO notifications (user_id, type, title, message, metadata_json, created_at)
     VALUES (?, 'welcome', ?, ?, ?, ?)`
  ).run(
    info.lastInsertRowid,
    "Welcome to ZENO VPN",
    `Your Account ID is ${accountCode}. Share this ID with the admin to receive a free VPN subscription.`,
    JSON.stringify({ accountCode }),
    now
  );

  res.status(201).json({
    clientToken,
    recoveryKey: subToken,
    profile: {
      id: Number(info.lastInsertRowid),
      username,
      accountCode,
      isActive: true,
      createdAt: now
    }
  });
});

// Recover account on a new phone or after reinstalling ZENO VPN
app.post("/api/client/recover", authLimiter, (req, res) => {
  const accountCode = String(req.body?.accountCode || "").trim().toUpperCase();
  const recoveryKey = String(req.body?.recoveryKey || "").trim();
  const deviceLabel = typeof req.body?.deviceLabel === "string" ? req.body.deviceLabel.trim().slice(0, 80) : "";

  if (!accountCode || !recoveryKey) {
    return res.status(400).json({ error: "Account ID and Recovery Key are required" });
  }

  const user = db
    .prepare("SELECT id, username, account_code, sub_token, is_active, created_at FROM users WHERE account_code = ?")
    .get(accountCode);

  if (!user || user.sub_token !== recoveryKey) {
    return res.status(401).json({ error: "Invalid Account ID or Recovery Key" });
  }
  if (user.is_active !== 1) {
    return res.status(403).json({ error: "Account is disabled" });
  }

  const newClientToken = crypto.randomBytes(32).toString("hex");
  db.prepare("UPDATE users SET auth_token_hash = ?, device_label = ?, last_ip = ? WHERE id = ?").run(
    hashToken(newClientToken),
    deviceLabel,
    getClientIp(req),
    user.id
  );

  res.json({
    clientToken: newClientToken,
    recoveryKey: user.sub_token,
    profile: {
      id: user.id,
      username: user.username,
      accountCode: user.account_code,
      isActive: true,
      createdAt: user.created_at
    }
  });
});

app.get("/api/client/me", clientLimiter, requireClient, (req, res) => {
  const user = req.user;
  db.prepare("UPDATE users SET last_fetched_at = ?, last_ip = ? WHERE id = ?").run(
    Date.now(),
    getClientIp(req),
    user.id
  );

  const activeEntitlement = getActiveEntitlementForUser(user.id);
  const history = db
    .prepare(
      `SELECT e.id, e.status, e.starts_at, e.expires_at, e.grant_reason, e.revoked_at, e.revoked_reason, e.created_at,
              p.name AS plan_name, p.description AS plan_description
       FROM user_entitlements e
       LEFT JOIN subscription_plans p ON p.id = e.plan_id
       WHERE e.user_id = ?
       ORDER BY e.created_at DESC
       LIMIT 25`
    )
    .all(user.id);

  const unreadCount = db
    .prepare(
      `SELECT COUNT(*) AS c
       FROM notifications n
       LEFT JOIN notification_reads nr ON nr.notification_id = n.id AND nr.user_id = ?
       WHERE (n.user_id = ? OR n.user_id IS NULL) AND nr.notification_id IS NULL`
    )
    .get(user.id, user.id).c;

  res.json({
    profile: {
      id: user.id,
      username: user.username,
      accountCode: user.account_code,
      recoveryKey: user.sub_token,
      isActive: user.is_active === 1,
      createdAt: user.created_at
    },
    subscription: activeEntitlement
      ? {
          hasActiveSubscription: true,
          entitlementId: activeEntitlement.id,
          planId: activeEntitlement.plan_id,
          planName: activeEntitlement.plan_name || "ZENO Pass",
          planDescription: activeEntitlement.plan_description || "",
          status: activeEntitlement.status,
          startsAt: activeEntitlement.starts_at,
          expiresAt: activeEntitlement.expires_at,
          grantReason: activeEntitlement.grant_reason
        }
      : {
          hasActiveSubscription: false,
          status: "none",
          expiresAt: null
        },
    history,
    unreadNotifications: unreadCount,
    serverTimestamp: Date.now()
  });
});

app.get("/api/client/configs", clientLimiter, requireClient, (req, res) => {
  const activeEntitlement = getActiveEntitlementForUser(req.user.id);
  if (!activeEntitlement) {
    return res.json({
      hasActiveSubscription: false,
      configs: [],
      message: "No active subscription. Request a free subscription from the ZENO admin."
    });
  }

  const nodes = getUserAllowedNodes(req.user.id);
  res.json({
    hasActiveSubscription: true,
    planName: activeEntitlement.plan_name || "ZENO Pass",
    expiresAt: activeEntitlement.expires_at,
    configs: nodes.map((n) => ({
      id: n.id,
      name: n.name,
      protocol: n.protocol,
      uri: n.uri,
      countryCode: n.country_code,
      groupName: n.group_name
    }))
  });
});

app.get("/api/client/notifications", clientLimiter, requireClient, (req, res) => {
  const rows = db
    .prepare(
      `SELECT n.id, n.type, n.title, n.message, n.metadata_json, n.created_at,
              CASE WHEN nr.notification_id IS NOT NULL THEN 1 ELSE 0 END AS is_read
       FROM notifications n
       LEFT JOIN notification_reads nr ON nr.notification_id = n.id AND nr.user_id = ?
       WHERE n.user_id = ? OR n.user_id IS NULL
       ORDER BY n.created_at DESC
       LIMIT 50`
    )
    .all(req.user.id, req.user.id);

  res.json({
    notifications: rows.map((r) => ({
      id: r.id,
      type: r.type,
      title: r.title,
      message: r.message,
      isRead: r.is_read === 1,
      createdAt: r.created_at
    }))
  });
});

app.post("/api/client/notifications/:id/read", clientLimiter, requireClient, (req, res) => {
  const notifId = Number(req.params.id);
  const notif = db
    .prepare("SELECT id FROM notifications WHERE id = ? AND (user_id = ? OR user_id IS NULL)")
    .get(notifId, req.user.id);

  if (!notif) return res.status(404).json({ error: "Notification not found" });

  db.prepare("INSERT OR IGNORE INTO notification_reads (user_id, notification_id, read_at) VALUES (?, ?, ?)").run(
    req.user.id,
    notifId,
    Date.now()
  );
  res.json({ read: true });
});

app.post("/api/client/notifications/read-all", clientLimiter, requireClient, (req, res) => {
  const unread = db
    .prepare(
      `SELECT n.id
       FROM notifications n
       LEFT JOIN notification_reads nr ON nr.notification_id = n.id AND nr.user_id = ?
       WHERE (n.user_id = ? OR n.user_id IS NULL) AND nr.notification_id IS NULL`
    )
    .all(req.user.id, req.user.id);

  const now = Date.now();
  const stmt = db.prepare("INSERT OR IGNORE INTO notification_reads (user_id, notification_id, read_at) VALUES (?, ?, ?)");
  for (const row of unread) {
    stmt.run(req.user.id, row.id, now);
  }
  res.json({ markedRead: unread.length });
});

// ============================================================================
// ADMIN AUTHENTICATION & PROFILE
// ============================================================================

app.post("/api/admin/login", authLimiter, (req, res) => {
  const { username, password } = req.body || {};
  if (typeof username !== "string" || typeof password !== "string") {
    return res.status(400).json({ error: "Username and password are required" });
  }

  const admin = db
    .prepare("SELECT id, username, password_hash, salt, role, is_active FROM admins WHERE username = ?")
    .get(username.trim());

  if (!admin || !verifyPassword(password, admin.salt, admin.password_hash)) {
    return res.status(401).json({ error: "Invalid credentials" });
  }
  if (admin.is_active !== 1) {
    return res.status(403).json({ error: "Admin account is disabled" });
  }

  db.prepare("UPDATE admins SET last_login_at = ? WHERE id = ?").run(Date.now(), admin.id);
  writeAuditLog({
    adminId: admin.id,
    adminUsername: admin.username,
    action: "ADMIN_LOGIN",
    targetType: "admin",
    targetId: admin.id,
    ipAddress: getClientIp(req)
  });

  res.json({
    token: signAdminToken({ sub: admin.id, username: admin.username, role: admin.role }, JWT_SECRET),
    admin: { id: admin.id, username: admin.username, role: admin.role }
  });
});

app.get("/api/admin/me", requireAdmin(JWT_SECRET), (req, res) => {
  res.json({ admin: req.admin });
});

app.post("/api/admin/change-password", requireAdmin(JWT_SECRET), (req, res) => {
  const { currentPassword, newPassword } = req.body || {};
  if (typeof currentPassword !== "string" || typeof newPassword !== "string" || newPassword.length < 8) {
    return res.status(400).json({ error: "New password must be at least 8 characters" });
  }

  const admin = db.prepare("SELECT id, username, password_hash, salt FROM admins WHERE id = ?").get(req.admin.id);
  if (!admin || !verifyPassword(currentPassword, admin.salt, admin.password_hash)) {
    return res.status(401).json({ error: "Current password is incorrect" });
  }

  const { salt, hash } = hashPassword(newPassword);
  db.prepare("UPDATE admins SET password_hash = ?, salt = ? WHERE id = ?").run(hash, salt, admin.id);

  writeAuditLog({
    adminId: admin.id,
    adminUsername: admin.username,
    action: "CHANGE_PASSWORD",
    targetType: "admin",
    targetId: admin.id,
    ipAddress: getClientIp(req)
  });

  res.json({ updated: true });
});

// ============================================================================
// ADMIN OVERVIEW DASHBOARD & AUDIT LOGS
// ============================================================================

app.get("/api/admin/dashboard", requireAdmin(JWT_SECRET), (_req, res) => {
  syncExpiredEntitlements();
  const now = Date.now();

  const stats = {
    totalUsers: db.prepare("SELECT COUNT(*) AS c FROM users").get().c,
    activeUsers: db.prepare("SELECT COUNT(*) AS c FROM users WHERE is_active = 1").get().c,
    activeSubscriptions: db
      .prepare("SELECT COUNT(DISTINCT user_id) AS c FROM user_entitlements WHERE status = 'active' AND expires_at > ?")
      .get(now).c,
    totalPlans: db.prepare("SELECT COUNT(*) AS c FROM subscription_plans WHERE is_active = 1").get().c,
    totalGroups: db.prepare("SELECT COUNT(*) AS c FROM config_groups WHERE is_active = 1").get().c,
    totalNodes: db.prepare("SELECT COUNT(*) AS c FROM nodes").get().c,
    enabledNodes: db.prepare("SELECT COUNT(*) AS c FROM nodes WHERE is_enabled = 1").get().c
  };

  const recentActivity = db
    .prepare("SELECT * FROM admin_audit_logs ORDER BY created_at DESC LIMIT 15")
    .all()
    .map((row) => ({
      ...row,
      details: (() => {
        try {
          return JSON.parse(row.details_json);
        } catch {
          return {};
        }
      })()
    }));

  res.json({ stats, recentActivity });
});

app.get("/api/admin/stats", requireAdmin(JWT_SECRET), (_req, res) => {
  syncExpiredEntitlements();
  res.json({
    totalUsers: db.prepare("SELECT COUNT(*) AS c FROM users").get().c,
    activeUsers: db.prepare("SELECT COUNT(*) AS c FROM users WHERE is_active = 1").get().c,
    totalNodes: db.prepare("SELECT COUNT(*) AS c FROM nodes").get().c,
    enabledNodes: db.prepare("SELECT COUNT(*) AS c FROM nodes WHERE is_enabled = 1").get().c
  });
});

app.get("/api/admin/audit-logs", requireAdmin(JWT_SECRET), (req, res) => {
  const limit = Math.min(Number(req.query.limit) || 50, 200);
  const logs = db
    .prepare("SELECT * FROM admin_audit_logs ORDER BY created_at DESC LIMIT ?")
    .all(limit)
    .map((row) => ({
      ...row,
      details: (() => {
        try {
          return JSON.parse(row.details_json);
        } catch {
          return {};
        }
      })()
    }));
  res.json({ logs });
});

// ============================================================================
// ADMIN USER MANAGEMENT
// ============================================================================

app.get("/api/admin/users", requireAdmin(JWT_SECRET), (req, res) => {
  syncExpiredEntitlements();
  const q = String(req.query.q || "").trim();
  const now = Date.now();

  let users;
  if (q) {
    const like = `%${q}%`;
    users = db
      .prepare(
        `SELECT u.id, u.username, u.account_code, u.sub_token, u.device_label, u.last_ip, u.is_active,
                u.expires_at, u.last_fetched_at, u.created_at,
                e.id AS active_entitlement_id, e.expires_at AS ent_expires_at, p.name AS active_plan_name
         FROM users u
         LEFT JOIN user_entitlements e ON e.id = (
           SELECT id FROM user_entitlements WHERE user_id = u.id AND status = 'active' AND expires_at > ? ORDER BY expires_at DESC LIMIT 1
         )
         LEFT JOIN subscription_plans p ON p.id = e.plan_id
         WHERE u.username LIKE ? OR u.account_code LIKE ? OR CAST(u.id AS TEXT) = ?
         ORDER BY u.id DESC
         LIMIT 100`
      )
      .all(now, like, like, q);
  } else {
    users = db
      .prepare(
        `SELECT u.id, u.username, u.account_code, u.sub_token, u.device_label, u.last_ip, u.is_active,
                u.expires_at, u.last_fetched_at, u.created_at,
                e.id AS active_entitlement_id, e.expires_at AS ent_expires_at, p.name AS active_plan_name
         FROM users u
         LEFT JOIN user_entitlements e ON e.id = (
           SELECT id FROM user_entitlements WHERE user_id = u.id AND status = 'active' AND expires_at > ? ORDER BY expires_at DESC LIMIT 1
         )
         LEFT JOIN subscription_plans p ON p.id = e.plan_id
         ORDER BY u.id DESC
         LIMIT 100`
      )
      .all(now);
  }

  res.json({ users });
});

app.get("/api/admin/users/:id", requireAdmin(JWT_SECRET), (req, res) => {
  const id = Number(req.params.id);
  syncExpiredEntitlements(id);

  const user = db
    .prepare(
      "SELECT id, username, account_code, sub_token, device_label, last_ip, is_active, expires_at, last_fetched_at, created_at FROM users WHERE id = ?"
    )
    .get(id);
  if (!user) return res.status(404).json({ error: "User not found" });

  const activeEntitlement = getActiveEntitlementForUser(id);
  const entitlements = db
    .prepare(
      `SELECT e.*, p.name AS plan_name
       FROM user_entitlements e
       LEFT JOIN subscription_plans p ON p.id = e.plan_id
       WHERE e.user_id = ?
       ORDER BY e.created_at DESC`
    )
    .all(id);

  res.json({ user, activeEntitlement: activeEntitlement || null, entitlements });
});

app.post("/api/admin/users", requireAdmin(JWT_SECRET), (req, res) => {
  const { username, planId, durationDays, reason } = req.body || {};
  if (typeof username !== "string" || username.trim().length < 2) {
    return res.status(400).json({ error: "Username must be at least 2 characters" });
  }

  const accountCode = generateAccountCode();
  const subToken = crypto.randomBytes(24).toString("hex");
  const now = Date.now();

  try {
    const info = db
      .prepare(
        "INSERT INTO users (username, account_code, sub_token, is_active, created_at) VALUES (?, ?, ?, 1, ?)"
      )
      .run(username.trim(), accountCode, subToken, now);

    const userId = Number(info.lastInsertRowid);

    // Optionally grant an initial free subscription on creation
    if (Number(durationDays) > 0) {
      const selectedPlanId = Number(planId) || db.prepare("SELECT id FROM subscription_plans WHERE is_active = 1 LIMIT 1").get()?.id || null;
      const expiresAt = now + Number(durationDays) * 86400 * 1000;
      db.prepare(
        `INSERT INTO user_entitlements (user_id, plan_id, status, starts_at, expires_at, granted_by_admin_id, grant_reason, created_at)
         VALUES (?, ?, 'active', ?, ?, ?, ?, ?)`
      ).run(userId, selectedPlanId, now, expiresAt, req.admin.id, String(reason || "Initial free grant").trim(), now);
      syncUserLegacyColumns(userId);
    }

    writeAuditLog({
      adminId: req.admin.id,
      adminUsername: req.admin.username,
      action: "CREATE_USER",
      targetType: "user",
      targetId: userId,
      details: { username: username.trim(), accountCode, durationDays: Number(durationDays) || 0 },
      ipAddress: getClientIp(req)
    });

    res.status(201).json({
      user: db.prepare("SELECT * FROM users WHERE id = ?").get(userId)
    });
  } catch (err) {
    res.status(String(err.message).includes("UNIQUE") ? 409 : 500).json({ error: "Username already exists" });
  }
});

app.patch("/api/admin/users/:id", requireAdmin(JWT_SECRET), (req, res) => {
  const id = Number(req.params.id);
  const existing = db.prepare("SELECT * FROM users WHERE id = ?").get(id);
  if (!existing) return res.status(404).json({ error: "User not found" });

  const activeVal = req.body?.is_active !== undefined ? (req.body.is_active ? 1 : 0) : existing.is_active;
  db.prepare("UPDATE users SET is_active = ? WHERE id = ?").run(activeVal, id);

  writeAuditLog({
    adminId: req.admin.id,
    adminUsername: req.admin.username,
    action: activeVal === 1 ? "ENABLE_USER" : "DISABLE_USER",
    targetType: "user",
    targetId: id,
    details: { username: existing.username, accountCode: existing.account_code },
    ipAddress: getClientIp(req)
  });

  res.json({ user: db.prepare("SELECT * FROM users WHERE id = ?").get(id) });
});

app.delete("/api/admin/users/:id", requireAdmin(JWT_SECRET, ["super_admin"]), (req, res) => {
  const id = Number(req.params.id);
  const existing = db.prepare("SELECT username, account_code FROM users WHERE id = ?").get(id);
  if (!existing) return res.status(404).json({ error: "User not found" });

  db.prepare("DELETE FROM users WHERE id = ?").run(id);
  writeAuditLog({
    adminId: req.admin.id,
    adminUsername: req.admin.username,
    action: "DELETE_USER",
    targetType: "user",
    targetId: id,
    details: existing,
    ipAddress: getClientIp(req)
  });
  res.json({ deleted: true });
});

// ============================================================================
// REMOTE FREE SUBSCRIPTION GRANTING, EXTENSION & REVOCATION
// ============================================================================

app.post("/api/admin/users/:id/grant", requireAdmin(JWT_SECRET), (req, res) => {
  const userId = Number(req.params.id);
  const user = db.prepare("SELECT id, username, account_code, is_active FROM users WHERE id = ?").get(userId);
  if (!user) return res.status(404).json({ error: "User not found" });

  const durationDays = Number(req.body?.durationDays);
  if (!Number.isFinite(durationDays) || durationDays <= 0 || durationDays > 3650) {
    return res.status(400).json({ error: "Duration must be between 1 and 3650 days" });
  }

  const requestedPlanId = Number(req.body?.planId);
  const plan = requestedPlanId
    ? db.prepare("SELECT id, name FROM subscription_plans WHERE id = ? AND is_active = 1").get(requestedPlanId)
    : db.prepare("SELECT id, name FROM subscription_plans WHERE is_active = 1 ORDER BY id ASC LIMIT 1").get();

  if (!plan) return res.status(400).json({ error: "Valid active subscription plan is required" });

  const reason = String(req.body?.reason || "Free subscription granted by ZENO Admin").trim().slice(0, 200);
  const now = Date.now();
  const expiresAt = now + Math.round(durationDays * 86400 * 1000);

  // Supersede any currently active entitlement cleanly
  db.prepare(
    "UPDATE user_entitlements SET status = 'revoked', revoked_at = ?, revoked_reason = 'Replaced by new subscription grant' WHERE user_id = ? AND status = 'active'"
  ).run(now, userId);

  const info = db
    .prepare(
      `INSERT INTO user_entitlements (user_id, plan_id, status, starts_at, expires_at, granted_by_admin_id, grant_reason, created_at)
       VALUES (?, ?, 'active', ?, ?, ?, ?, ?)`
    )
    .run(userId, plan.id, now, expiresAt, req.admin.id, reason, now);

  syncUserLegacyColumns(userId);

  // Send automatic notification to the user
  db.prepare(
    `INSERT INTO notifications (user_id, type, title, message, metadata_json, created_at)
     VALUES (?, 'subscription_granted', ?, ?, ?, ?)`
  ).run(
    userId,
    `Free ${plan.name} Activated!`,
    `You received ${durationDays} day(s) of ${plan.name}. ${reason ? `Note: ${reason}` : ""}`.trim(),
    JSON.stringify({ entitlementId: Number(info.lastInsertRowid), planId: plan.id, durationDays, expiresAt }),
    now
  );

  writeAuditLog({
    adminId: req.admin.id,
    adminUsername: req.admin.username,
    action: "GRANT_SUBSCRIPTION",
    targetType: "user",
    targetId: userId,
    details: {
      username: user.username,
      accountCode: user.account_code,
      planName: plan.name,
      durationDays,
      expiresAt,
      reason
    },
    ipAddress: getClientIp(req)
  });

  res.status(201).json({
    entitlement: getActiveEntitlementForUser(userId)
  });
});

app.post("/api/admin/entitlements/:id/extend", requireAdmin(JWT_SECRET), (req, res) => {
  const entId = Number(req.params.id);
  const addDays = Number(req.body?.addDays);
  if (!Number.isFinite(addDays) || addDays <= 0 || addDays > 3650) {
    return res.status(400).json({ error: "addDays must be between 1 and 3650" });
  }

  const ent = db
    .prepare(
      `SELECT e.*, u.username, u.account_code, p.name AS plan_name
       FROM user_entitlements e
       INNER JOIN users u ON u.id = e.user_id
       LEFT JOIN subscription_plans p ON p.id = e.plan_id
       WHERE e.id = ?`
    )
    .get(entId);

  if (!ent) return res.status(404).json({ error: "Entitlement not found" });
  if (ent.status === "revoked") return res.status(400).json({ error: "Cannot extend a revoked subscription" });

  const now = Date.now();
  const baseTime = Math.max(ent.expires_at, now);
  const newExpiresAt = baseTime + Math.round(addDays * 86400 * 1000);

  db.prepare("UPDATE user_entitlements SET status = 'active', expires_at = ? WHERE id = ?").run(newExpiresAt, entId);
  syncUserLegacyColumns(ent.user_id);

  db.prepare(
    `INSERT INTO notifications (user_id, type, title, message, metadata_json, created_at)
     VALUES (?, 'subscription_extended', ?, ?, ?, ?)`
  ).run(
    ent.user_id,
    "Subscription Extended",
    `Your ${ent.plan_name || "ZENO VPN"} subscription was extended by ${addDays} day(s).`,
    JSON.stringify({ entitlementId: entId, addDays, newExpiresAt }),
    now
  );

  writeAuditLog({
    adminId: req.admin.id,
    adminUsername: req.admin.username,
    action: "EXTEND_SUBSCRIPTION",
    targetType: "entitlement",
    targetId: entId,
    details: { userId: ent.user_id, username: ent.username, addDays, newExpiresAt },
    ipAddress: getClientIp(req)
  });

  res.json({ entitlement: getActiveEntitlementForUser(ent.user_id) });
});

app.post("/api/admin/entitlements/:id/revoke", requireAdmin(JWT_SECRET), (req, res) => {
  const entId = Number(req.params.id);
  const reason = String(req.body?.reason || "Revoked by administrator").trim().slice(0, 200);

  const ent = db
    .prepare(
      `SELECT e.*, u.username, u.account_code, p.name AS plan_name
       FROM user_entitlements e
       INNER JOIN users u ON u.id = e.user_id
       LEFT JOIN subscription_plans p ON p.id = e.plan_id
       WHERE e.id = ?`
    )
    .get(entId);

  if (!ent) return res.status(404).json({ error: "Entitlement not found" });

  const now = Date.now();
  db.prepare("UPDATE user_entitlements SET status = 'revoked', revoked_at = ?, revoked_reason = ? WHERE id = ?").run(
    now,
    reason,
    entId
  );
  syncUserLegacyColumns(ent.user_id);

  db.prepare(
    `INSERT INTO notifications (user_id, type, title, message, metadata_json, created_at)
     VALUES (?, 'subscription_revoked', ?, ?, ?, ?)`
  ).run(
    ent.user_id,
    "Subscription Revoked",
    `Your ${ent.plan_name || "ZENO VPN"} access has been revoked. Reason: ${reason}`,
    JSON.stringify({ entitlementId: entId, reason }),
    now
  );

  writeAuditLog({
    adminId: req.admin.id,
    adminUsername: req.admin.username,
    action: "REVOKE_SUBSCRIPTION",
    targetType: "entitlement",
    targetId: entId,
    details: { userId: ent.user_id, username: ent.username, reason },
    ipAddress: getClientIp(req)
  });

  res.json({ revoked: true });
});

// ============================================================================
// SUBSCRIPTION PLANS & CONFIGURATION GROUPS
// ============================================================================

app.get("/api/admin/plans", requireAdmin(JWT_SECRET), (_req, res) => {
  const plans = db.prepare("SELECT * FROM subscription_plans ORDER BY id ASC").all();
  const groupLinks = db
    .prepare(
      `SELECT pcg.plan_id, g.id AS group_id, g.name AS group_name
       FROM plan_config_groups pcg
       INNER JOIN config_groups g ON g.id = pcg.group_id`
    )
    .all();

  const byPlan = new Map();
  for (const link of groupLinks) {
    if (!byPlan.has(link.plan_id)) byPlan.set(link.plan_id, []);
    byPlan.get(link.plan_id).push({ id: link.group_id, name: link.group_name });
  }

  res.json({
    plans: plans.map((p) => ({
      ...p,
      groups: byPlan.get(p.id) || []
    }))
  });
});

app.post("/api/admin/plans", requireAdmin(JWT_SECRET), (req, res) => {
  const name = String(req.body?.name || "").trim().slice(0, 60);
  const description = String(req.body?.description || "").trim().slice(0, 200);
  const defaultDurationDays = Math.max(1, Math.min(365, Number(req.body?.defaultDurationDays) || 7));
  const groupIds = Array.isArray(req.body?.groupIds) ? req.body.groupIds.map(Number).filter(Boolean) : [];

  if (name.length < 2) return res.status(400).json({ error: "Plan name is required" });

  const now = Date.now();
  const info = db
    .prepare(
      "INSERT INTO subscription_plans (name, description, default_duration_days, is_active, created_at) VALUES (?, ?, ?, 1, ?)"
    )
    .run(name, description, defaultDurationDays, now);

  const planId = Number(info.lastInsertRowid);
  const linkStmt = db.prepare("INSERT OR IGNORE INTO plan_config_groups (plan_id, group_id) VALUES (?, ?)");
  for (const gid of groupIds) {
    linkStmt.run(planId, gid);
  }

  writeAuditLog({
    adminId: req.admin.id,
    adminUsername: req.admin.username,
    action: "CREATE_PLAN",
    targetType: "plan",
    targetId: planId,
    details: { name, defaultDurationDays, groupIds },
    ipAddress: getClientIp(req)
  });

  res.status(201).json({ plan: db.prepare("SELECT * FROM subscription_plans WHERE id = ?").get(planId) });
});

app.put("/api/admin/plans/:id/groups", requireAdmin(JWT_SECRET), (req, res) => {
  const planId = Number(req.params.id);
  const plan = db.prepare("SELECT id, name FROM subscription_plans WHERE id = ?").get(planId);
  if (!plan) return res.status(404).json({ error: "Plan not found" });

  const groupIds = Array.isArray(req.body?.groupIds) ? req.body.groupIds.map(Number).filter(Boolean) : [];
  db.prepare("DELETE FROM plan_config_groups WHERE plan_id = ?").run(planId);
  const linkStmt = db.prepare("INSERT OR IGNORE INTO plan_config_groups (plan_id, group_id) VALUES (?, ?)");
  for (const gid of groupIds) {
    linkStmt.run(planId, gid);
  }

  writeAuditLog({
    adminId: req.admin.id,
    adminUsername: req.admin.username,
    action: "UPDATE_PLAN_GROUPS",
    targetType: "plan",
    targetId: planId,
    details: { planName: plan.name, groupIds },
    ipAddress: getClientIp(req)
  });

  res.json({ updated: true });
});

app.delete("/api/admin/plans/:id", requireAdmin(JWT_SECRET, ["super_admin"]), (req, res) => {
  const planId = Number(req.params.id);
  const resDel = db.prepare("DELETE FROM subscription_plans WHERE id = ?").run(planId);
  if (resDel.changes === 0) return res.status(404).json({ error: "Plan not found" });
  res.json({ deleted: true });
});

app.get("/api/admin/groups", requireAdmin(JWT_SECRET), (_req, res) => {
  const groups = db
    .prepare(
      `SELECT g.*, (SELECT COUNT(*) FROM nodes n WHERE n.group_id = g.id) AS node_count
       FROM config_groups g
       ORDER BY g.id ASC`
    )
    .all();
  res.json({ groups });
});

app.post("/api/admin/groups", requireAdmin(JWT_SECRET), (req, res) => {
  const name = String(req.body?.name || "").trim().slice(0, 60);
  const description = String(req.body?.description || "").trim().slice(0, 200);
  if (name.length < 2) return res.status(400).json({ error: "Group name is required" });

  const info = db
    .prepare("INSERT INTO config_groups (name, description, is_active, created_at) VALUES (?, ?, 1, ?)")
    .run(name, description, Date.now());

  writeAuditLog({
    adminId: req.admin.id,
    adminUsername: req.admin.username,
    action: "CREATE_GROUP",
    targetType: "group",
    targetId: info.lastInsertRowid,
    details: { name },
    ipAddress: getClientIp(req)
  });

  res.status(201).json({ group: db.prepare("SELECT * FROM config_groups WHERE id = ?").get(info.lastInsertRowid) });
});

app.delete("/api/admin/groups/:id", requireAdmin(JWT_SECRET, ["super_admin"]), (req, res) => {
  const id = Number(req.params.id);
  const del = db.prepare("DELETE FROM config_groups WHERE id = ?").run(id);
  if (del.changes === 0) return res.status(404).json({ error: "Group not found" });
  res.json({ deleted: true });
});

// ============================================================================
// ADMIN SERVER / CONFIGURATION NODES
// ============================================================================

app.get("/api/admin/nodes", requireAdmin(JWT_SECRET), (_req, res) => {
  const nodes = db
    .prepare(
      `SELECT n.*, g.name AS group_name
       FROM nodes n
       LEFT JOIN config_groups g ON g.id = n.group_id
       ORDER BY n.sort_order ASC, n.id DESC`
    )
    .all();
  res.json({ nodes });
});

app.post("/api/admin/nodes", requireAdmin(JWT_SECRET), (req, res) => {
  const { name, uri, groupId, countryCode } = req.body || {};
  if (typeof uri !== "string" || uri.trim().length < 10) {
    return res.status(400).json({ error: "Valid proxy URI (vless://, vmess://, trojan://, ss://) is required" });
  }

  const cleanUri = uri.trim();
  const scheme = cleanUri.split("://")[0]?.toUpperCase() || "CUSTOM";
  const cleanName = typeof name === "string" && name.trim() ? name.trim().slice(0, 80) : `${scheme} Node`;
  const cleanCountry = typeof countryCode === "string" && countryCode.trim() ? countryCode.trim().toUpperCase().slice(0, 4) : "UN";
  const defaultGroup = Number(groupId) || db.prepare("SELECT id FROM config_groups WHERE is_active = 1 ORDER BY id ASC LIMIT 1").get()?.id || null;
  const now = Date.now();

  const info = db
    .prepare(
      `INSERT INTO nodes (name, protocol, uri, group_id, country_code, is_enabled, updated_at, created_at)
       VALUES (?, ?, ?, ?, ?, 1, ?, ?)`
    )
    .run(cleanName, scheme, cleanUri, defaultGroup, cleanCountry, now, now);

  writeAuditLog({
    adminId: req.admin.id,
    adminUsername: req.admin.username,
    action: "CREATE_NODE",
    targetType: "node",
    targetId: info.lastInsertRowid,
    details: { name: cleanName, protocol: scheme, groupId: defaultGroup },
    ipAddress: getClientIp(req)
  });

  res.status(201).json({ node: db.prepare("SELECT * FROM nodes WHERE id = ?").get(info.lastInsertRowid) });
});

app.patch("/api/admin/nodes/:id", requireAdmin(JWT_SECRET), (req, res) => {
  const id = Number(req.params.id);
  const existing = db.prepare("SELECT * FROM nodes WHERE id = ?").get(id);
  if (!existing) return res.status(404).json({ error: "Node not found" });

  const nextEnabled = req.body?.is_enabled !== undefined ? (req.body.is_enabled ? 1 : 0) : existing.is_enabled;
  const nextName = typeof req.body?.name === "string" && req.body.name.trim() ? req.body.name.trim().slice(0, 80) : existing.name;
  const nextUri = typeof req.body?.uri === "string" && req.body.uri.trim().length >= 10 ? req.body.uri.trim() : existing.uri;
  const nextGroupId = req.body?.group_id !== undefined ? (Number(req.body.group_id) || null) : existing.group_id;

  db.prepare("UPDATE nodes SET name = ?, uri = ?, group_id = ?, is_enabled = ?, updated_at = ? WHERE id = ?").run(
    nextName,
    nextUri,
    nextGroupId,
    nextEnabled,
    Date.now(),
    id
  );

  writeAuditLog({
    adminId: req.admin.id,
    adminUsername: req.admin.username,
    action: "UPDATE_NODE",
    targetType: "node",
    targetId: id,
    details: { name: nextName, is_enabled: nextEnabled, group_id: nextGroupId },
    ipAddress: getClientIp(req)
  });

  res.json({ node: db.prepare("SELECT * FROM nodes WHERE id = ?").get(id) });
});

app.delete("/api/admin/nodes/:id", requireAdmin(JWT_SECRET), (req, res) => {
  const id = Number(req.params.id);
  const existing = db.prepare("SELECT name FROM nodes WHERE id = ?").get(id);
  if (!existing) return res.status(404).json({ error: "Node not found" });

  db.prepare("DELETE FROM nodes WHERE id = ?").run(id);
  writeAuditLog({
    adminId: req.admin.id,
    adminUsername: req.admin.username,
    action: "DELETE_NODE",
    targetType: "node",
    targetId: id,
    details: existing,
    ipAddress: getClientIp(req)
  });
  res.json({ deleted: true });
});

// ============================================================================
// ADMIN NOTIFICATIONS & ANNOUNCEMENTS
// ============================================================================

app.get("/api/admin/notifications", requireAdmin(JWT_SECRET), (_req, res) => {
  const list = db
    .prepare(
      `SELECT n.*, u.username AS target_username, u.account_code AS target_account_code
       FROM notifications n
       LEFT JOIN users u ON u.id = n.user_id
       ORDER BY n.created_at DESC
       LIMIT 50`
    )
    .all();
  res.json({ notifications: list });
});

app.post("/api/admin/notifications", requireAdmin(JWT_SECRET), (req, res) => {
  const title = String(req.body?.title || "").trim().slice(0, 100);
  const message = String(req.body?.message || "").trim().slice(0, 500);
  const userId = req.body?.userId ? Number(req.body.userId) : null;

  if (!title || !message) {
    return res.status(400).json({ error: "Title and message are required" });
  }

  if (userId) {
    const targetUser = db.prepare("SELECT id FROM users WHERE id = ?").get(userId);
    if (!targetUser) return res.status(404).json({ error: "Target user not found" });
  }

  const now = Date.now();
  const info = db
    .prepare(
      "INSERT INTO notifications (user_id, type, title, message, metadata_json, created_at) VALUES (?, ?, ?, ?, '{}', ?)"
    )
    .run(userId, userId ? "direct" : "broadcast", title, message, now);

  if (!userId) {
    db.prepare("UPDATE announcements SET title = ?, message = ?, updated_at = ? WHERE id = 1").run(title, message, now);
  }

  writeAuditLog({
    adminId: req.admin.id,
    adminUsername: req.admin.username,
    action: userId ? "SEND_USER_NOTIFICATION" : "SEND_BROADCAST_NOTIFICATION",
    targetType: "notification",
    targetId: info.lastInsertRowid,
    details: { userId, title },
    ipAddress: getClientIp(req)
  });

  res.status(201).json({ id: Number(info.lastInsertRowid), sent: true });
});

app.post("/api/admin/announcement", requireAdmin(JWT_SECRET), (req, res) => {
  const title = String(req.body?.title || "").trim().slice(0, 80);
  const message = String(req.body?.message || "").trim().slice(0, 320);
  const now = Date.now();
  db.prepare("UPDATE announcements SET title = ?, message = ?, updated_at = ? WHERE id = 1").run(title, message, now);
  res.json({ title, message, updated_at: now });
});

app.listen(PORT, "0.0.0.0", () => {
  console.log(`ZENO VPN backend v1.1.0 listening on http://0.0.0.0:${PORT}`);
});
