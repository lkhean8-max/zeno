import crypto from "node:crypto";
import { db, hashToken } from "./db.js";

export function hashPassword(password, salt = crypto.randomBytes(16).toString("hex")) {
  const hash = crypto.pbkdf2Sync(password, salt, 100000, 64, "sha512").toString("hex");
  return { salt, hash };
}

export function verifyPassword(password, salt, expectedHash) {
  if (!password || !salt || !expectedHash) return false;
  const hash = crypto.pbkdf2Sync(password, salt, 100000, 64, "sha512").toString("hex");
  const a = Buffer.from(hash, "hex");
  const b = Buffer.from(expectedHash, "hex");
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

export function ensureBootstrapAdmin() {
  const username = (process.env.ADMIN_USERNAME || "admin").trim();
  const password = process.env.ADMIN_PASSWORD || "ZenoAdmin_2026";
  const existing = db.prepare("SELECT id FROM admins LIMIT 1").get();
  if (!existing) {
    const { salt, hash } = hashPassword(password);
    db.prepare(
      "INSERT INTO admins (username, password_hash, salt, role, is_active, created_at) VALUES (?, ?, ?, 'super_admin', 1, ?)"
    ).run(username, hash, salt, Date.now());
  }
}

export function signAdminToken(payload, secret) {
  const header = Buffer.from(JSON.stringify({ alg: "HS256", typ: "JWT" })).toString("base64url");
  const body = Buffer.from(
    JSON.stringify({
      ...payload,
      iat: Math.floor(Date.now() / 1000),
      exp: Math.floor(Date.now() / 1000) + 86400
    })
  ).toString("base64url");
  const sig = crypto.createHmac("sha256", secret).update(header + "." + body).digest("base64url");
  return header + "." + body + "." + sig;
}

export function requireAdmin(secret, allowedRoles = ["super_admin", "moderator"]) {
  return (req, res, next) => {
    const auth = req.headers.authorization || "";
    const token = auth.startsWith("Bearer ") ? auth.slice(7).trim() : "";
    const parts = token.split(".");
    if (parts.length !== 3) return res.status(401).json({ error: "Unauthorized" });

    const expectedSig = crypto
      .createHmac("sha256", secret)
      .update(parts[0] + "." + parts[1])
      .digest("base64url");

    const sigA = Buffer.from(parts[2]);
    const sigB = Buffer.from(expectedSig);
    if (sigA.length !== sigB.length || !crypto.timingSafeEqual(sigA, sigB)) {
      return res.status(401).json({ error: "Invalid token signature" });
    }

    try {
      const data = JSON.parse(Buffer.from(parts[1], "base64url").toString("utf8"));
      if (data.exp && data.exp < Math.floor(Date.now() / 1000)) {
        return res.status(401).json({ error: "Token expired" });
      }

      const adminRow = db
        .prepare("SELECT id, username, role, is_active FROM admins WHERE id = ?")
        .get(Number(data.sub));

      if (!adminRow || adminRow.is_active !== 1) {
        return res.status(403).json({ error: "Admin account disabled or not found" });
      }

      if (!allowedRoles.includes(adminRow.role)) {
        return res.status(403).json({ error: "Insufficient permissions for this action" });
      }

      req.admin = {
        id: adminRow.id,
        username: adminRow.username,
        role: adminRow.role
      };
      next();
    } catch {
      res.status(401).json({ error: "Invalid token payload" });
    }
  };
}

export function requireClient(req, res, next) {
  const auth = req.headers.authorization || "";
  const rawToken = auth.startsWith("Bearer ") ? auth.slice(7).trim() : "";
  if (!rawToken || rawToken.length < 24) {
    return res.status(401).json({ error: "Client authentication required" });
  }

  const tokenHash = hashToken(rawToken);
  const user = db
    .prepare(
      "SELECT id, username, account_code, sub_token, is_active, expires_at, data_limit_bytes, used_bytes, created_at FROM users WHERE auth_token_hash = ?"
    )
    .get(tokenHash);

  if (!user) {
    return res.status(401).json({ error: "Invalid or revoked client session" });
  }

  if (user.is_active !== 1) {
    return res.status(403).json({ error: "Account has been disabled by administrator" });
  }

  req.user = user;
  next();
}
