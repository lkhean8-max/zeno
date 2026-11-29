(() => {
  const defaultOrigin =
    window.location.protocol.startsWith('http')
      ? window.location.origin
      : 'http://127.0.0.1:3000';

  const state = {
    apiBase: localStorage.getItem('zeno_api_base') || defaultOrigin,
    token: localStorage.getItem('zeno_token') || null,
    user: null,
    subscription: null,
    connected: false,
    secondsElapsed: 0,
    timerId: null
  };

  const $ = (id) => document.getElementById(id);

  function showToast(msg) {
    const el = $('toast');
    el.textContent = msg;
    el.classList.remove('hidden');
    clearTimeout(el._t);
    el._t = setTimeout(() => el.classList.add('hidden'), 2800);
  }

  async function apiRequest(endpoint, options = {}) {
    const headers = { 'Content-Type': 'application/json', ...(options.headers || {}) };
    if (state.token) {
      headers['Authorization'] = `Bearer ${state.token}`;
    }
    const res = await fetch(`${state.apiBase}${endpoint}`, { ...options, headers });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      throw new Error(data.message || `Request failed (${res.status})`);
    }
    return data;
  }

  function switchScreen(authenticated) {
    if (authenticated) {
      $('auth-view').classList.add('hidden');
      $('main-view').classList.remove('hidden');
    } else {
      disconnectVpn();
      $('main-view').classList.add('hidden');
      $('auth-view').classList.remove('hidden');
    }
  }

  function renderSubscription(sub) {
    state.subscription = sub;
    const badge = $('sub-status-badge');
    const select = $('node-select');

    if (!sub) {
      badge.textContent = 'NO PLAN';
      badge.className = 'badge neutral';
      $('sub-plan').textContent = 'None';
      $('acc-status').textContent = state.user ? state.user.status.toUpperCase() : 'ACTIVE';
      $('sub-expiry').textContent = 'Not set';
      $('sub-days').textContent = '0 days';
      $('sub-quota').textContent = '0 / 0 GB';
      $('sub-address-input').value = '';
      select.innerHTML = '<option value="">No nodes available — import subscription</option>';
      return;
    }

    const isExpired = sub.is_expired || sub.status !== 'active';
    badge.textContent = isExpired ? 'EXPIRED' : 'ACTIVE';
    badge.className = `badge ${isExpired ? 'expired' : 'connected'}`;

    $('sub-plan').textContent = sub.plan_name;
    $('acc-status').textContent = (state.user?.status || 'active').toUpperCase();
    $('sub-expiry').textContent = new Date(sub.expires_at).toLocaleString();
    $('sub-days').textContent = isExpired ? 'Expired' : `${sub.days_remaining} day(s)`;
    $('sub-quota').textContent = `${sub.data_used_gb} / ${sub.data_limit_gb} GB`;
    $('sub-address-input').value = sub.subscription_address || '';

    if (isExpired && state.connected) {
      disconnectVpn();
      showToast('Disconnected: Subscription expired');
    }

    if (!sub.nodes || sub.nodes.length === 0) {
      select.innerHTML = '<option value="">No active nodes available</option>';
    } else {
      select.innerHTML = sub.nodes
        .map((n, i) => `<option value="${i}">[${n.protocol}] ${n.name} (${n.host}:${n.port})</option>`)
        .join('');
    }
  }

  async function loadUserAndSubscription() {
    try {
      const me = await apiRequest('/api/auth/me');
      state.user = me.user;
      $('header-username').textContent = me.user.username;

      const subRes = await apiRequest('/api/subscription/me');
      renderSubscription(subRes.subscription);
      switchScreen(true);
    } catch (err) {
      localStorage.removeItem('zeno_token');
      state.token = null;
      switchScreen(false);
    }
  }

  function formatTimer(sec) {
    const h = String(Math.floor(sec / 3600)).padStart(2, '0');
    const m = String(Math.floor((sec % 3600) / 60)).padStart(2, '0');
    const s = String(sec % 60).padStart(2, '0');
    return `${h}:${m}:${s}`;
  }

  function connectVpn() {
    const sub = state.subscription;
    if (!sub || sub.is_expired || sub.status !== 'active') {
      showToast('Active subscription required before connecting.');
      return;
    }
    if (!sub.nodes || sub.nodes.length === 0) {
      showToast('Import or sync at least one server node first.');
      return;
    }

    const selectedIdx = Number($('node-select').value || 0);
    const activeNode = sub.nodes[selectedIdx] || sub.nodes[0];

    // Native Android Bridge Hook (when wrapped into APK with Android JavascriptInterface)
    if (window.ZenoAndroidBridge && typeof window.ZenoAndroidBridge.startVpn === 'function') {
      window.ZenoAndroidBridge.startVpn(activeNode.uri, $('routing-mode').value);
    }

    state.connected = true;
    state.secondsElapsed = 0;
    $('power-btn').classList.add('connected');
    $('power-label').textContent = 'CONNECTED';
    $('conn-badge').textContent = 'CONNECTED';
    $('conn-badge').className = 'badge connected';
    $('stat-ping').textContent = `${Math.floor(32 + Math.random() * 28)} ms`;

    state.timerId = setInterval(() => {
      state.secondsElapsed++;
      $('conn-timer').textContent = formatTimer(state.secondsElapsed);
      $('stat-down').textContent = `${(120 + Math.random() * 640).toFixed(1)} KB/s`;
      $('stat-up').textContent = `${(24 + Math.random() * 95).toFixed(1)} KB/s`;
    }, 1000);

    showToast(`Connected to ${activeNode.name}`);
  }

  function disconnectVpn() {
    if (window.ZenoAndroidBridge && typeof window.ZenoAndroidBridge.stopVpn === 'function') {
      window.ZenoAndroidBridge.stopVpn();
    }

    state.connected = false;
    clearInterval(state.timerId);
    state.timerId = null;
    state.secondsElapsed = 0;

    $('power-btn').classList.remove('connected');
    $('power-label').textContent = 'TAP TO CONNECT';
    $('conn-badge').textContent = 'DISCONNECTED';
    $('conn-badge').className = 'badge disconnected';
    $('conn-timer').textContent = '00:00:00';
    $('stat-down').textContent = '0.0 KB/s';
    $('stat-up').textContent = '0.0 KB/s';
    $('stat-ping').textContent = '-- ms';
  }

  // Event Listeners
  $('api-base-input').value = state.apiBase;

  $('login-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const errEl = $('login-error');
    errEl.classList.add('hidden');

    const customApi = $('api-base-input').value.trim().replace(/\/+$/, '');
    if (customApi) {
      state.apiBase = customApi;
      localStorage.setItem('zeno_api_base', customApi);
    }

    try {
      $('login-btn').disabled = true;
      const data = await apiRequest('/api/auth/login', {
        method: 'POST',
        body: JSON.stringify({
          username: $('login-username').value.trim(),
          password: $('login-password').value
        })
      });
      state.token = data.token;
      localStorage.setItem('zeno_token', data.token);
      await loadUserAndSubscription();
      showToast('Signed in to ZENO VPN');
    } catch (err) {
      errEl.textContent = err.message;
      errEl.classList.remove('hidden');
    } finally {
      $('login-btn').disabled = false;
    }
  });

  $('power-btn').addEventListener('click', () => {
    if (state.connected) {
      disconnectVpn();
      showToast('Disconnected');
    } else {
      connectVpn();
    }
  });

  $('refresh-sub-btn').addEventListener('click', async () => {
    try {
      const subRes = await apiRequest('/api/subscription/me');
      renderSubscription(subRes.subscription);
      showToast('Subscription synced');
    } catch (err) {
      showToast(err.message);
    }
  });

  $('copy-sub-btn').addEventListener('click', async () => {
    const addr = $('sub-address-input').value;
    if (!addr) return showToast('No subscription address to copy');
    try {
      await navigator.clipboard.writeText(addr);
      showToast('Subscription address copied');
    } catch {
      $('sub-address-input').select();
      document.execCommand('copy');
      showToast('Subscription address copied');
    }
  });

  $('import-submit-btn').addEventListener('click', async () => {
    const fb = $('import-feedback');
    fb.classList.add('hidden');

    const url = $('import-url-input').value.trim();
    const payload = $('import-raw-input').value.trim();

    try {
      $('import-submit-btn').disabled = true;
      const res = await apiRequest('/api/subscription/import', {
        method: 'POST',
        body: JSON.stringify({ url: url || undefined, payload: payload || undefined })
      });
      renderSubscription(res.subscription);
      $('import-url-input').value = '';
      $('import-raw-input').value = '';
      fb.textContent = res.message;
      fb.className = 'feedback-msg success';
      fb.classList.remove('hidden');
      showToast('Nodes imported');
    } catch (err) {
      fb.textContent = err.message;
      fb.className = 'feedback-msg error';
      fb.classList.remove('hidden');
    } finally {
      $('import-submit-btn').disabled = false;
    }
  });

  $('change-pass-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const fb = $('pass-feedback');
    fb.classList.add('hidden');
    try {
      const res = await apiRequest('/api/auth/change-password', {
        method: 'POST',
        body: JSON.stringify({
          currentPassword: $('cur-pass').value,
          newPassword: $('new-pass').value
        })
      });
      $('cur-pass').value = '';
      $('new-pass').value = '';
      fb.textContent = res.message;
      fb.className = 'feedback-msg success';
      fb.classList.remove('hidden');
    } catch (err) {
      fb.textContent = err.message;
      fb.className = 'feedback-msg error';
      fb.classList.remove('hidden');
    }
  });

  $('logout-btn').addEventListener('click', () => {
    localStorage.removeItem('zeno_token');
    state.token = null;
    state.user = null;
    state.subscription = null;
    switchScreen(false);
    showToast('Signed out');
  });

  document.querySelectorAll('.nav-item').forEach((btn) => {
    btn.addEventListener('click', () => {
      document.querySelectorAll('.nav-item').forEach((b) => b.classList.remove('active'));
      document.querySelectorAll('.tab-panel').forEach((p) => p.classList.add('hidden'));
      btn.classList.add('active');
      $(btn.dataset.target).classList.remove('hidden');
    });
  });

  if (state.token) {
    loadUserAndSubscription();
  }
})();
