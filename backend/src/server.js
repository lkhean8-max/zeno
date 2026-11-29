import "dotenv/config";
import express from "express";
import cors from "cors";
import helmet from "helmet";
import rateLimit from "express-rate-limit";
import crypto from "node:crypto";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { db } from "./db.js";
import { ensureBootstrapAdmin, verifyPassword, signAdminToken, requireAdmin } from "./auth.js";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const adminPanelDir = path.resolve(__dirname, "../../admin-panel");

const PORT = Number(process.env.PORT || 8080);
const JWT_SECRET = process.env.JWT_SECRET;
if (!JWT_SECRET || JWT_SECRET.length < 32) {
  console.error("FATAL: JWT_SECRET must be set and at least 32 characters long.");
  process.exit(1);
}

ensureBootstrapAdmin();

const app = express();
app.use(helmet({ contentSecurityPolicy: false }));
app.use(cors({ origin: process.env.CORS_ORIGIN || "*" }));
app.use(express.json({ limit: "256kb" }));
app.use("/admin", express.static(adminPanelDir));

const authLimiter = rateLimit({ windowMs: 15 * 60 * 1000, max: 20, standardHeaders: true, legacyHeaders: false });
const subLimiter = rateLimit({ windowMs: 60 * 1000, max: 60, standardHeaders: true, legacyHeaders: false });

app.get("/api/health", (_req, res) => res.json({ status: "ok", service: "zeno-vpn-backend", timestamp: Date.now() }));

app.get("/api/announcement", (_req, res) => {
  const row = db.prepare("SELECT title, message, updated_at FROM announcements WHERE id = 1").get();
  res.json(row || { title: "", message: "", updated_at: 0 });
});

app.post("/api/admin/announcement", requireAdmin(JWT_SECRET), (req, res) => {
  const title = String(req.body?.title || "").trim().slice(0, 80);
  const message = String(req.body?.message || "").trim().slice(0, 320);
  const now = Date.now();
  db.prepare("UPDATE announcements SET title = ?, message = ?, updated_at = ? WHERE id = 1").run(title, message, now);
  res.json({ title, message, updated_at: now });
});

app.post("/api/admin/login", authLimiter, (req, res) => {
  const { username, password } = req.body || {};
  if (typeof username !== "string" || typeof password !== "string") return res.status(400).json({ error: "Username and password are required" });
  const admin = db.prepare("SELECT id, username, password_hash, salt FROM admins WHERE username = ?").get(username.trim());
  if (!admin || !verifyPassword(password, admin.salt, admin.password_hash)) return res.status(401).json({ error: "Invalid credentials" });
  res.json({ token: signAdminToken({ sub: admin.id, username: admin.username }, JWT_SECRET), username: admin.username });
});

app.get("/api/admin/stats", requireAdmin(JWT_SECRET), (_req, res) => {
  res.json({
    totalUsers: db.prepare("SELECT COUNT(*) AS c FROM users").get().c,
    activeUsers: db.prepare("SELECT COUNT(*) AS c FROM users WHERE is_active = 1").get().c,
    totalNodes: db.prepare("SELECT COUNT(*) AS c FROM nodes").get().c,
    enabledNodes: db.prepare("SELECT COUNT(*) AS c FROM nodes WHERE is_enabled = 1").get().c
  });
});

app.get("/api/admin/users", requireAdmin(JWT_SECRET), (_req, res) => {
  res.json({ users: db.prepare("SELECT id, username, sub_token, is_active, expires_at, data_limit_bytes, used_bytes, last_fetched_at, created_at FROM users ORDER BY id DESC").all() });
});

app.post("/api/admin/users", requireAdmin(JWT_SECRET), (req, res) => {
  const { username, expiresDays, dataLimitGb } = req.body || {};
  if (typeof username !== "string" || username.trim().length < 2) return res.status(400).json({ error: "Username must be at least 2 characters" });
  const subToken = crypto.randomBytes(24).toString("hex");
  const now = Date.now();
  const expiresAt = Number(expiresDays) > 0 ? now + Number(expiresDays) * 86400 * 1000 : null;
  const dataLimitBytes = Number(dataLimitGb) > 0 ? Math.floor(Number(dataLimitGb) * 1024 * 1024 * 1024) : 0;
  try {
    const info = db.prepare("INSERT INTO users (username, sub_token, is_active, expires_at, data_limit_bytes, created_at) VALUES (?, ?, 1, ?, ?, ?)").run(username.trim(), subToken, expiresAt, dataLimitBytes, now);
    res.status(201).json({ user: db.prepare("SELECT * FROM users WHERE id = ?").get(info.lastInsertRowid) });
  } catch (err) {
    res.status(String(err.message).includes("UNIQUE") ? 409 : 500).json({ error: "Failed to create user" });
  }
});

app.patch("/api/admin/users/:id", requireAdmin(JWT_SECRET), (req, res) => {
  const id = Number(req.params.id);
  const existing = db.prepare("SELECT * FROM users WHERE id = ?").get(id);
  if (!existing) return res.status(404).json({ error: "User not found" });
  const activeVal = req.body?.is_active !== undefined ? (req.body.is_active ? 1 : 0) : existing.is_active;
  db.prepare("UPDATE users SET is_active = ? WHERE id = ?").run(activeVal, id);
  res.json({ user: db.prepare("SELECT * FROM users WHERE id = ?").get(id) });
});

app.delete("/api/admin/users/:id", requireAdmin(JWT_SECRET), (req, res) => {
  const result = db.prepare("DELETE FROM users WHERE id = ?").run(Number(req.params.id));
  if (result.changes === 0) return res.status(404).json({ error: "User not found" });
  res.json({ deleted: true });
});

app.get("/api/admin/nodes", requireAdmin(JWT_SECRET), (_req, res) => {
  res.json({ nodes: db.prepare("SELECT * FROM nodes ORDER BY id DESC").all() });
});

app.post("/api/admin/nodes", requireAdmin(JWT_SECRET), (req, res) => {
  const { name, uri } = req.body || {};
  if (typeof uri !== "string" || uri.trim().length < 10) return res.status(400).json({ error: "Valid proxy URI is required" });
  const cleanUri = uri.trim();
  const scheme = cleanUri.split("://")[0]?.toUpperCase() || "CUSTOM";
  const cleanName = (typeof name === "string" && name.trim()) ? name.trim() : scheme + " Node";
  const info = db.prepare("INSERT INTO nodes (name, protocol, uri, is_enabled, created_at) VALUES (?, ?, ?, 1, ?)").run(cleanName, scheme, cleanUri, Date.now());
  res.status(201).json({ node: db.prepare("SELECT * FROM nodes WHERE id = ?").get(info.lastInsertRowid) });
});

app.patch("/api/admin/nodes/:id", requireAdmin(JWT_SECRET), (req, res) => {
  const id = Number(req.params.id);
  const existing = db.prepare("SELECT * FROM nodes WHERE id = ?").get(id);
  if (!existing) return res.status(404).json({ error: "Node not found" });
  const nextEnabled = req.body?.is_enabled !== undefined ? (req.body.is_enabled ? 1 : 0) : existing.is_enabled;
  db.prepare("UPDATE nodes SET is_enabled = ? WHERE id = ?").run(nextEnabled, id);
  res.json({ node: db.prepare("SELECT * FROM nodes WHERE id = ?").get(id) });
});

app.delete("/api/admin/nodes/:id", requireAdmin(JWT_SECRET), (req, res) => {
  const result = db.prepare("DELETE FROM nodes WHERE id = ?").run(Number(req.params.id));
  if (result.changes === 0) return res.status(404).json({ error: "Node not found" });
  res.json({ deleted: true });
});

app.get("/sub/:token", subLimiter, (req, res) => {
  const token = String(req.params.token || "").trim();
  if (!/^[a-f0-9]{32,64}$/i.test(token)) return res.status(400).type("text/plain").send("Invalid subscription token");
  const user = db.prepare("SELECT * FROM users WHERE sub_token = ?").get(token);
  if (!user) return res.status(404).type("text/plain").send("Subscription not found");
  if (!user.is_active) return res.status(403).type("text/plain").send("Subscription disabled");
  if (user.expires_at && user.expires_at < Date.now()) return res.status(403).type("text/plain").send("Subscription expired");
  if (user.data_limit_bytes > 0 && user.used_bytes >= user.data_limit_bytes) return res.status(403).type("text/plain").send("Traffic quota exceeded");
  db.prepare("UPDATE users SET last_fetched_at = ? WHERE id = ?").run(Date.now(), user.id);
  const enabledNodes = db.prepare("SELECT uri FROM nodes WHERE is_enabled = 1 ORDER BY id ASC").all();
  const base64Payload = Buffer.from(enabledNodes.map((n) => n.uri).join("\n"), "utf8").toString("base64");
  const expireSec = user.expires_at ? Math.floor(user.expires_at / 1000) : 0;
  res.setHeader("Subscription-Userinfo", "upload=0; download=" + user.used_bytes + "; total=" + user.data_limit_bytes + "; expire=" + expireSec);
  res.type("text/plain; charset=utf-8").send(base64Payload);
});

app.listen(PORT, "0.0.0.0", () => {
  console.log("ZENO VPN Backend + Admin Panel listening on http://0.0.0.0:" + PORT + "/admin");
});
