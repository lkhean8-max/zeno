const express = require('express');
const crypto = require('crypto');
const { v4: uuidv4 } = require('uuid');
const { queryOne, execute } = require('../config/db');
const { authenticateToken } = require('../middleware/auth');
const { parseSubscriptionPayload, encodeNodesToBase64 } = require('../utils/subParser');

const router = express.Router();

function computeSubState(sub) {
  if (!sub) return null;
  const now = new Date();
  const expiresAt = new Date(sub.expires_at);
  const isExpired = expiresAt.getTime() <= now.getTime();
  const effectiveStatus = isExpired ? 'expired' : sub.status;
  const msRemaining = Math.max(0, expiresAt.getTime() - now.getTime());
  const daysRemaining = Math.ceil(msRemaining / (1000 * 60 * 60 * 24));

  let nodes = [];
  try {
    nodes = JSON.parse(sub.raw_nodes || '[]');
  } catch {
    nodes = [];
  }

  return {
    id: sub.id,
    sub_token: sub.sub_token,
    plan_name: sub.plan_name,
    sub_url: sub.sub_url,
    status: effectiveStatus,
    is_expired: isExpired,
    expires_at: sub.expires_at,
    days_remaining: isExpired ? 0 : daysRemaining,
    data_limit_gb: sub.data_limit_gb,
    data_used_gb: sub.data_used_gb,
    node_count: nodes.length,
    nodes: effectiveStatus === 'active' ? nodes : [],
    updated_at: sub.updated_at
  };
}

// GET /api/subscription/me - Authenticated user fetches their subscription
router.get('/me', authenticateToken, (req, res) => {
  const sub = queryOne('SELECT * FROM subscriptions WHERE user_id = ? ORDER BY created_at DESC LIMIT 1', [
    req.user.id
  ]);

  if (!sub) {
    return res.json({
      success: true,
      subscription: null,
      message: 'No active subscription found. Import a subscription link or contact admin.'
    });
  }

  const baseUrl = `${req.protocol}://${req.get('host')}`;
  const formatted = computeSubState(sub);
  formatted.subscription_address = `${baseUrl}/api/subscription/feed/${sub.sub_token}`;

  return res.json({
    success: true,
    subscription: formatted
  });
});

// POST /api/subscription/import - User imports a subscription URL or raw node/Base64 payload
router.post('/import', authenticateToken, async (req, res) => {
  try {
    const { payload, url } = req.body || {};
    let rawContent = '';
    let sourceUrl = null;

    if (url && typeof url === 'string' && url.trim()) {
      const trimmedUrl = url.trim();
      let parsedUrl;
      try {
        parsedUrl = new URL(trimmedUrl);
      } catch {
        return res.status(400).json({ success: false, message: 'Invalid subscription URL format.' });
      }

      if (!['http:', 'https:'].includes(parsedUrl.protocol)) {
        return res.status(400).json({ success: false, message: 'Only HTTP/HTTPS URLs are supported.' });
      }

      sourceUrl = trimmedUrl;
      const controller = new AbortController();
      const timeout = setTimeout(() => controller.abort(), 8000);

      try {
        const response = await fetch(trimmedUrl, {
          signal: controller.signal,
          headers: { 'User-Agent': 'ZENO-VPN/1.0' }
        });
        clearTimeout(timeout);
        if (!response.ok) {
          return res.status(400).json({
            success: false,
            message: `Remote subscription server returned HTTP ${response.status}.`
          });
        }
        rawContent = await response.text();
      } catch (fetchErr) {
        clearTimeout(timeout);
        return res.status(400).json({
          success: false,
          message: `Could not reach subscription URL: ${fetchErr.message}`
        });
      }
    } else if (payload && typeof payload === 'string' && payload.trim()) {
      rawContent = payload.trim();
    } else {
      return res.status(400).json({
        success: false,
        message: 'Provide either a valid subscription URL or raw node/Base64 data.'
      });
    }

    const parsedNodes = parseSubscriptionPayload(rawContent);
    if (parsedNodes.length === 0) {
      return res.status(400).json({
        success: false,
        message: 'No valid VLESS, VMess, Trojan, Shadowsocks, or Hysteria2 nodes found in payload.'
      });
    }

    const now = new Date().toISOString();
    const existingSub = queryOne('SELECT * FROM subscriptions WHERE user_id = ? ORDER BY created_at DESC LIMIT 1', [
      req.user.id
    ]);

    if (existingSub) {
      execute(
        `UPDATE subscriptions
         SET sub_url = COALESCE(?, sub_url), raw_nodes = ?, updated_at = ?
         WHERE id = ?`,
        [sourceUrl, JSON.stringify(parsedNodes), now, existingSub.id]
      );
    } else {
      const defaultExpiry = new Date(Date.now() + 30 * 24 * 60 * 60 * 1000).toISOString();
      const subToken = crypto.randomBytes(20).toString('hex');
      execute(
        `INSERT INTO subscriptions
         (id, user_id, sub_token, plan_name, sub_url, raw_nodes, data_limit_gb, data_used_gb, status, expires_at, created_at, updated_at)
         VALUES (?, ?, ?, 'Imported Custom Plan', ?, ?, 100, 0, 'active', ?, ?, ?)`,
        [uuidv4(), req.user.id, subToken, sourceUrl, JSON.stringify(parsedNodes), defaultExpiry, now, now]
      );
    }

    const updatedSub = queryOne('SELECT * FROM subscriptions WHERE user_id = ? ORDER BY created_at DESC LIMIT 1', [
      req.user.id
    ]);
    const baseUrl = `${req.protocol}://${req.get('host')}`;
    const formatted = computeSubState(updatedSub);
    formatted.subscription_address = `${baseUrl}/api/subscription/feed/${updatedSub.sub_token}`;

    return res.json({
      success: true,
      message: `Successfully imported ${parsedNodes.length} server node(s).`,
      subscription: formatted
    });
  } catch (err) {
    console.error('[Subscription Import Error]', err);
    return res.status(500).json({ success: false, message: 'Failed to process subscription import.' });
  }
});

// GET /api/subscription/feed/:token - Standard Base64 subscription endpoint for VPN clients
router.get('/feed/:token', (req, res) => {
  const token = (req.params.token || '').trim();
  if (!token) {
    return res.status(400).send('Invalid subscription token');
  }

  const sub = queryOne(
    `SELECT s.*, u.status AS user_status
     FROM subscriptions s
     JOIN users u ON s.user_id = u.id
     WHERE s.sub_token = ?`,
    [token]
  );

  if (!sub || sub.user_status !== 'active') {
    return res.status(404).send('Subscription not found or account disabled');
  }

  const isExpired = new Date(sub.expires_at).getTime() <= Date.now();
  if (isExpired || sub.status !== 'active') {
    return res.status(403).send('Subscription expired or suspended');
  }

  let nodes = [];
  try {
    nodes = JSON.parse(sub.raw_nodes || '[]');
  } catch {
    nodes = [];
  }

  const expireUnix = Math.floor(new Date(sub.expires_at).getTime() / 1000);
  const totalBytes = Math.floor(sub.data_limit_gb * 1024 * 1024 * 1024);
  const usedBytes = Math.floor(sub.data_used_gb * 1024 * 1024 * 1024);

  res.setHeader('Content-Type', 'text/plain; charset=utf-8');
  res.setHeader('Profile-Title', 'ZENO VPN');
  res.setHeader(
    'Subscription-Userinfo',
    `upload=0; download=${usedBytes}; total=${totalBytes}; expire=${expireUnix}`
  );

  return res.send(encodeNodesToBase64(nodes));
});

module.exports = router;
