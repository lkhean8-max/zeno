const express = require('express');
const bcrypt = require('bcryptjs');
const crypto = require('crypto');
const { v4: uuidv4 } = require('uuid');
const { queryAll, queryOne, execute, logAudit } = require('../config/db');
const { authenticateToken, requireAdmin } = require('../middleware/auth');
const { parseSubscriptionPayload } = require('../utils/subParser');

const router = express.Router();

// Protect all admin routes
router.use(authenticateToken, requireAdmin);

// GET /api/admin/stats - Dashboard metrics
router.get('/stats', (req, res) => {
  const users = queryAll('SELECT id, status, role FROM users');
  const subs = queryAll('SELECT id, status, expires_at FROM subscriptions');
  const now = Date.now();

  let activeSubs = 0;
  let expiredSubs = 0;
  for (const s of subs) {
    if (s.status === 'active' && new Date(s.expires_at).getTime() > now) {
      activeSubs++;
    } else {
      expiredSubs++;
    }
  }

  return res.json({
    success: true,
    stats: {
      total_users: users.length,
      active_users: users.filter((u) => u.status === 'active').length,
      disabled_users: users.filter((u) => u.status !== 'active').length,
      total_subscriptions: subs.length,
      active_subscriptions: activeSubs,
      expired_subscriptions: expiredSubs
    }
  });
});

// GET /api/admin/users - List & search users with their latest subscription
router.get('/users', (req, res) => {
  const search = (req.query.search || '').trim().toLowerCase();
  const rows = queryAll(`
    SELECT
      u.id, u.username, u.email, u.role, u.status, u.created_at, u.updated_at,
      s.id AS sub_id, s.sub_token, s.plan_name, s.status AS sub_status,
      s.expires_at, s.data_limit_gb, s.data_used_gb, s.raw_nodes
    FROM users u
    LEFT JOIN subscriptions s ON s.id = (
      SELECT id FROM subscriptions WHERE user_id = u.id ORDER BY created_at DESC LIMIT 1
    )
    ORDER BY u.created_at DESC
  `);

  const baseUrl = `${req.protocol}://${req.get('host')}`;
  const formatted = rows
    .filter((r) => {
      if (!search) return true;
      return (
        r.username.toLowerCase().includes(search) ||
        (r.email && r.email.toLowerCase().includes(search)) ||
        r.id.toLowerCase().includes(search)
      );
    })
    .map((r) => {
      let nodeCount = 0;
      try {
        nodeCount = JSON.parse(r.raw_nodes || '[]').length;
      } catch {
        nodeCount = 0;
      }
      const isExpired = r.expires_at ? new Date(r.expires_at).getTime() <= Date.now() : false;
      return {
        id: r.id,
        username: r.username,
        email: r.email,
        role: r.role,
        status: r.status,
        created_at: r.created_at,
        subscription: r.sub_id
          ? {
              id: r.sub_id,
              sub_token: r.sub_token,
              subscription_address: `${baseUrl}/api/subscription/feed/${r.sub_token}`,
              plan_name: r.plan_name,
              status: isExpired ? 'expired' : r.sub_status,
              expires_at: r.expires_at,
              data_limit_gb: r.data_limit_gb,
              data_used_gb: r.data_used_gb,
              node_count: nodeCount
            }
          : null
      };
    });

  return res.json({ success: true, users: formatted });
});

// POST /api/admin/users - Create user (and optional initial subscription)
router.post('/users', async (req, res) => {
  try {
    const { username, email, password, role, plan_name, expiry_days, data_limit_gb, raw_nodes } = req.body || {};

    if (!username || !password || typeof username !== 'string' || typeof password !== 'string') {
      return res.status(400).json({ success: false, message: 'Username and password are required.' });
    }

    const cleanUser = username.trim();
    if (cleanUser.length < 3 || password.length < 6) {
      return res.status(400).json({
        success: false,
        message: 'Username must be at least 3 characters and password at least 6 characters.'
      });
    }

    const exists = queryOne('SELECT id FROM users WHERE username = ?', [cleanUser]);
    if (exists) {
      return res.status(409).json({ success: false, message: 'Username already exists.' });
    }

    const now = new Date().toISOString();
    const userId = uuidv4();
    const userRole = role === 'admin' ? 'admin' : 'user';
    const hash = await bcrypt.hash(password, 12);

    execute(
      `INSERT INTO users (id, username, email, password_hash, role, status, created_at, updated_at)
       VALUES (?, ?, ?, ?, ?, 'active', ?, ?)`,
      [userId, cleanUser, email ? email.trim() : null, hash, userRole, now, now]
    );

    const days = Number(expiry_days) > 0 ? Number(expiry_days) : 30;
    const expiresAt = new Date(Date.now() + days * 24 * 60 * 60 * 1000).toISOString();
    const parsedNodes = raw_nodes ? parseSubscriptionPayload(raw_nodes) : [];
    const subToken = crypto.randomBytes(20).toString('hex');

    execute(
      `INSERT INTO subscriptions
       (id, user_id, sub_token, plan_name, raw_nodes, data_limit_gb, data_used_gb, status, expires_at, created_at, updated_at)
       VALUES (?, ?, ?, ?, ?, ?, 0, 'active', ?, ?, ?)`,
      [
        uuidv4(),
        userId,
        subToken,
        (plan_name || 'ZENO Pro 30D').trim(),
        JSON.stringify(parsedNodes),
        Number(data_limit_gb) > 0 ? Number(data_limit_gb) : 100,
        expiresAt,
        now,
        now
      ]
    );

    logAudit({
      adminId: req.user.id,
      adminUsername: req.user.username,
      action: 'CREATE_USER',
      targetType: 'user',
      targetId: userId,
      details: `Created user ${cleanUser} (${userRole}) with ${days}d subscription`,
      ip: req.ip
    });

    return res.status(201).json({ success: true, message: `User '${cleanUser}' created.`, user_id: userId });
  } catch (err) {
    console.error('[Admin Create User Error]', err);
    return res.status(500).json({ success: false, message: 'Failed to create user.' });
  }
});

// PUT /api/admin/users/:id - Edit user details, status (enable/disable), or reset password
router.put('/users/:id', async (req, res) => {
  try {
    const target = queryOne('SELECT * FROM users WHERE id = ?', [req.params.id]);
    if (!target) {
      return res.status(404).json({ success: false, message: 'User not found.' });
    }

    const { email, status, role, password } = req.body || {};
    const now = new Date().toISOString();
    const nextEmail = email !== undefined ? (email ? email.trim() : null) : target.email;
    const nextStatus = status && ['active', 'disabled'].includes(status) ? status : target.status;
    const nextRole = role && ['user', 'admin'].includes(role) ? role : target.role;

    if (target.id === req.user.id && nextStatus !== 'active') {
      return res.status(400).json({ success: false, message: 'You cannot disable your own admin account.' });
    }

    let nextHash = target.password_hash;
    if (password && typeof password === 'string' && password.trim().length >= 6) {
      nextHash = await bcrypt.hash(password.trim(), 12);
    }

    execute(
      `UPDATE users SET email = ?, status = ?, role = ?, password_hash = ?, updated_at = ? WHERE id = ?`,
      [nextEmail, nextStatus, nextRole, nextHash, now, target.id]
    );

    logAudit({
      adminId: req.user.id,
      adminUsername: req.user.username,
      action: 'UPDATE_USER',
      targetType: 'user',
      targetId: target.id,
      details: `Updated ${target.username}: status=${nextStatus}, role=${nextRole}${password ? ', password reset' : ''}`,
      ip: req.ip
    });

    return res.json({ success: true, message: 'User updated successfully.' });
  } catch (err) {
    console.error('[Admin Update User Error]', err);
    return res.status(500).json({ success: false, message: 'Failed to update user.' });
  }
});

// DELETE /api/admin/users/:id - Delete user and subscriptions
router.delete('/users/:id', (req, res) => {
  const target = queryOne('SELECT * FROM users WHERE id = ?', [req.params.id]);
  if (!target) {
    return res.status(404).json({ success: false, message: 'User not found.' });
  }

  if (target.id === req.user.id) {
    return res.status(400).json({ success: false, message: 'You cannot delete your own admin account.' });
  }

  execute('DELETE FROM subscriptions WHERE user_id = ?', [target.id]);
  execute('DELETE FROM users WHERE id = ?', [target.id]);

  logAudit({
    adminId: req.user.id,
    adminUsername: req.user.username,
    action: 'DELETE_USER',
    targetType: 'user',
    targetId: target.id,
    details: `Deleted user ${target.username}`,
    ip: req.ip
  });

  return res.json({ success: true, message: `User '${target.username}' deleted.` });
});

// POST /api/admin/subscriptions/:userId - Generate, update, or import subscription for a user
router.post('/subscriptions/:userId', (req, res) => {
  const user = queryOne('SELECT * FROM users WHERE id = ?', [req.params.userId]);
  if (!user) {
    return res.status(404).json({ success: false, message: 'Target user not found.' });
  }

  const { plan_name, expires_at, extend_days, status, data_limit_gb, raw_nodes, regenerate_token } = req.body || {};
  const now = new Date().toISOString();
  const existing = queryOne('SELECT * FROM subscriptions WHERE user_id = ? ORDER BY created_at DESC LIMIT 1', [
    user.id
  ]);

  let finalExpiry;
  if (expires_at) {
    const parsedDate = new Date(expires_at);
    if (isNaN(parsedDate.getTime())) {
      return res.status(400).json({ success: false, message: 'Invalid expiry date format.' });
    }
    finalExpiry = parsedDate.toISOString();
  } else if (extend_days && Number(extend_days) > 0) {
    const baseTime =
      existing && new Date(existing.expires_at).getTime() > Date.now()
        ? new Date(existing.expires_at).getTime()
        : Date.now();
    finalExpiry = new Date(baseTime + Number(extend_days) * 24 * 60 * 60 * 1000).toISOString();
  } else if (existing) {
    finalExpiry = existing.expires_at;
  } else {
    finalExpiry = new Date(Date.now() + 30 * 24 * 60 * 60 * 1000).toISOString();
  }

  let nodesJson = existing ? existing.raw_nodes : '[]';
  let importedCount = null;
  if (raw_nodes !== undefined && raw_nodes !== null && String(raw_nodes).trim() !== '') {
    const parsed = parseSubscriptionPayload(String(raw_nodes));
    if (parsed.length === 0) {
      return res.status(400).json({
        success: false,
        message: 'No valid VLESS/VMess/Trojan/SS/Hysteria2 nodes detected in subscription payload.'
      });
    }
    nodesJson = JSON.stringify(parsed);
    importedCount = parsed.length;
  }

  const nextStatus = status && ['active', 'suspended', 'expired'].includes(status)
    ? status
    : existing
    ? existing.status
    : 'active';

  const nextPlan = plan_name ? String(plan_name).trim() : existing ? existing.plan_name : 'ZENO Pro';
  const nextLimit = data_limit_gb && Number(data_limit_gb) > 0
    ? Number(data_limit_gb)
    : existing
    ? existing.data_limit_gb
    : 100;

  if (existing) {
    const nextToken = regenerate_token ? crypto.randomBytes(20).toString('hex') : existing.sub_token;
    execute(
      `UPDATE subscriptions
       SET sub_token = ?, plan_name = ?, raw_nodes = ?, data_limit_gb = ?, status = ?, expires_at = ?, updated_at = ?
       WHERE id = ?`,
      [nextToken, nextPlan, nodesJson, nextLimit, nextStatus, finalExpiry, now, existing.id]
    );
  } else {
    const subToken = crypto.randomBytes(20).toString('hex');
    execute(
      `INSERT INTO subscriptions
       (id, user_id, sub_token, plan_name, raw_nodes, data_limit_gb, data_used_gb, status, expires_at, created_at, updated_at)
       VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?)`,
      [uuidv4(), user.id, subToken, nextPlan, nodesJson, nextLimit, nextStatus, finalExpiry, now, now]
    );
  }

  logAudit({
    adminId: req.user.id,
    adminUsername: req.user.username,
    action: 'UPDATE_SUBSCRIPTION',
    targetType: 'subscription',
    targetId: user.id,
    details: `Updated sub for ${user.username}: status=${nextStatus}, expires=${finalExpiry}${
      importedCount !== null ? `, imported ${importedCount} nodes` : ''
    }`,
    ip: req.ip
  });

  return res.json({
    success: true,
    message: `Subscription updated for ${user.username}.${
      importedCount !== null ? ` Imported ${importedCount} node(s).` : ''
    }`
  });
});

// GET /api/admin/audit-logs - View recent security & admin audit events
router.get('/audit-logs', (req, res) => {
  const logs = queryAll('SELECT * FROM audit_logs ORDER BY created_at DESC LIMIT 100');
  return res.json({ success: true, logs });
});

module.exports = router;
