const SUPPORTED_SCHEMES = ['vless://', 'vmess://', 'trojan://', 'ss://', 'hy2://', 'hysteria2://'];

function tryDecodeBase64(str) {
  try {
    const cleaned = str.trim().replace(/\s+/g, '');
    if (!/^[A-Za-z0-9+/=_-]+$/.test(cleaned)) return null;
    const normalized = cleaned.replace(/-/g, '+').replace(/_/g, '/');
    const decoded = Buffer.from(normalized, 'base64').toString('utf8');
    if (SUPPORTED_SCHEMES.some((s) => decoded.includes(s))) {
      return decoded;
    }
    return null;
  } catch {
    return null;
  }
}

function extractNodeMeta(uri, idx) {
  const trimmed = uri.trim();
  const scheme = trimmed.split('://')[0].toUpperCase();
  let name = `ZENO Node ${idx + 1}`;
  let host = 'hidden';
  let port = '443';

  try {
    if (trimmed.startsWith('vmess://')) {
      const jsonStr = Buffer.from(trimmed.slice(8), 'base64').toString('utf8');
      const obj = JSON.parse(jsonStr);
      name = obj.ps || name;
      host = obj.add || host;
      port = String(obj.port || port);
    } else {
      const hashIdx = trimmed.indexOf('#');
      if (hashIdx !== -1) {
        name = decodeURIComponent(trimmed.slice(hashIdx + 1)).trim() || name;
      }
      const atIdx = trimmed.indexOf('@');
      if (atIdx !== -1) {
        const afterAt = trimmed.slice(atIdx + 1).split(/[?#]/)[0];
        const parts = afterAt.split(':');
        host = parts[0] || host;
        port = parts[1] || port;
      }
    }
  } catch {
    // Fallback to defaults if URI has custom parameters
  }

  return {
    id: `node_${idx + 1}`,
    name,
    protocol: scheme,
    host,
    port,
    uri: trimmed
  };
}

function parseSubscriptionPayload(rawInput) {
  if (!rawInput || typeof rawInput !== 'string') {
    return [];
  }

  let content = rawInput.trim();
  const decoded = tryDecodeBase64(content);
  if (decoded) {
    content = decoded;
  }

  const lines = content
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter((l) => SUPPORTED_SCHEMES.some((scheme) => l.toLowerCase().startsWith(scheme)));

  return lines.map((line, idx) => extractNodeMeta(line, idx));
}

function encodeNodesToBase64(nodes) {
  if (!Array.isArray(nodes) || nodes.length === 0) return '';
  const raw = nodes.map((n) => n.uri).join('\n');
  return Buffer.from(raw, 'utf8').toString('base64');
}

module.exports = {
  parseSubscriptionPayload,
  encodeNodesToBase64
};
