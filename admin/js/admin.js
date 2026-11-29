(() => {
  const apiBase = window.location.origin;
  let token = localStorage.getItem('zeno_admin_token') || null;
  let cachedUsers = [];

  const $ = (id) => document.getElementById(id);

  async function api(path, opts = {}) {
    const headers = { 'Content-Type': 'application/json', ...(opts.headers || {}) };
    if (token) headers['Authorization'] = `Bearer ${token}`;
    const res = await fetch(`${apiBase}${path}`, { ...opts, headers });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.message || `HTTP ${res.status}`);
    return data;
  }

  function escapeHtml(str) {
    return String(str ?? '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function showConsole(show) {
    $('admin-login-view').classList.toggle('hidden', show);
    $('admin-console-view').classList.toggle('hidden', !show);
  }

  async function loadDashboard() {
    try {
      const me = await api('/api/auth/me');
      if (me.user.role !== 'admin') {
        throw new Error('Admin privileges required');
      }
      $('adm-who').textContent = `Signed in as ${me.user.username}`;
      $('api-url-display').textContent = `${apiBase}/api`;

      const [statsRes, usersRes, logsRes, healthRes] = await Promise.all([
        api('/api/admin/stats'),
        api('/api/admin/users'),
        api('/api/admin/audit-logs'),
        api('/api/health')
      ]);

      const s = statsRes.stats;
      $('st-total-users').textContent = s.total_users;
      $('st-active-users').textContent = s.active_users;
      $('st-active-subs').textContent = s.active_subscriptions;
      $('st-expired-subs').textContent = s.expired_subscriptions;

      $('api-health-status').textContent = healthRes.success ? 'ONLINE' : 'DEGRADED';

      cachedUsers = usersRes.users || [];
      renderUsers(cachedUsers);
      renderLogs(logsRes.logs || []);
      showConsole(true);
    } catch (err) {
      localStorage.removeItem('zeno_admin_token');
      token = null;
      showConsole(false);
    }
  }

  function renderUsers(list) {
    const container = $('users-list');
    if (list.length === 0) {
      container.innerHTML = '<p class="muted">No users found.</p>';
      return;
    }

    container.innerHTML = list
      .map((u) => {
        const sub = u.subscription;
        const subBadge = sub
          ? `<span class="badge ${sub.status === 'active' ? 'ok' : 'bad'}">${escapeHtml(sub.status)}</span>`
          : `<span class="badge bad">No Sub</span>`;
        const expiryText = sub ? new Date(sub.expires_at).toLocaleDateString() : 'N/A';
        const nodesText = sub ? `${sub.node_count} node(s)` : '0 nodes';

        return `
          <div class="user-item">
            <div>
              <div>
                <strong>${escapeHtml(u.username)}</strong>
                <span class="badge role">${escapeHtml(u.role)}</span>
                <span class="badge ${u.status === 'active' ? 'ok' : 'bad'}">${escapeHtml(u.status)}</span>
                ${subBadge}
              </div>
              <div class="muted" style="margin-top:6px;">
                Plan: ${escapeHtml(sub?.plan_name || 'None')} &bull; Expires: ${escapeHtml(expiryText)} &bull; ${escapeHtml(nodesText)}
              </div>
              ${
                sub
                  ? `<div class="muted" style="margin-top:4px;font-size:11px;word-break:break-all;">Feed: ${escapeHtml(
                      sub.subscription_address
                    )}</div>`
                  : ''
              }
            </div>
            <div class="item-actions">
              <button class="btn-ghost" data-edit="${escapeHtml(u.id)}">Manage</button>
              <button class="btn-danger-sm" data-del="${escapeHtml(u.id)}" data-name="${escapeHtml(u.username)}">Delete</button>
            </div>
          </div>
        `;
      })
      .join('');

    container.querySelectorAll('[data-edit]').forEach((btn) => {
      btn.addEventListener('click', () => openEditModal(btn.dataset.edit));
    });

    container.querySelectorAll('[data-del]').forEach((btn) => {
      btn.addEventListener('click', async () => {
        if (!confirm(`Permanently delete user "${btn.dataset.name}"?`)) return;
        try {
          await api(`/api/admin/users/${btn.dataset.del}`, { method: 'DELETE' });
          await loadDashboard();
        } catch (err) {
          alert(err.message);
        }
      });
    });
  }

  function renderLogs(logs) {
    const el = $('audit-list');
    if (logs.length === 0) {
      el.innerHTML = '<p class="muted">No audit logs recorded yet.</p>';
      return;
    }
    el.innerHTML = logs
      .map(
        (l) => `
        <div class="audit-row">
          <div><strong>[${escapeHtml(l.action)}]</strong> by <strong>${escapeHtml(l.admin_username)}</strong> &mdash; <span class="muted">${new Date(
          l.created_at
        ).toLocaleString()}</span></div>
          <div class="muted" style="margin-top:4px;">${escapeHtml(l.details)}</div>
        </div>`
      )
      .join('');
  }

  function openEditModal(userId) {
    const u = cachedUsers.find((x) => x.id === userId);
    if (!u) return;

    $('modal-title').textContent = `Manage: ${u.username}`;
    $('edit-user-id').value = u.id;
    $('edit-status').value = u.status;
    $('edit-role').value = u.role;
    $('edit-new-pass').value = '';

    const sub = u.subscription;
    $('sub-plan-name').value = sub?.plan_name || 'ZENO Pro';
    $('sub-state').value = sub?.status === 'suspended' ? 'suspended' : 'active';
    $('sub-extend-days').value = '';
    $('sub-exact-date').value = '';
    $('sub-limit').value = sub?.data_limit_gb || 100;
    $('sub-regen-token').checked = false;
    $('sub-import-nodes').value = '';
    $('modal-feedback').classList.add('hidden');

    $('edit-modal').classList.remove('hidden');
  }

  // Events
  $('admin-login-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const errEl = $('adm-login-err');
    errEl.classList.add('hidden');
    try {
      const res = await api('/api/auth/login', {
        method: 'POST',
        body: JSON.stringify({
          username: $('adm-user').value.trim(),
          password: $('adm-pass').value
        })
      });
      if (res.user.role !== 'admin') {
        throw new Error('This account does not have administrator access.');
      }
      token = res.token;
      localStorage.setItem('zeno_admin_token', token);
      await loadDashboard();
    } catch (err) {
      errEl.textContent = err.message;
      errEl.classList.remove('hidden');
    }
  });

  $('adm-logout-btn').addEventListener('click', () => {
    localStorage.removeItem('zeno_admin_token');
    token = null;
    showConsole(false);
  });

  $('refresh-all-btn').addEventListener('click', loadDashboard);

  $('user-search').addEventListener('input', (e) => {
    const q = e.target.value.trim().toLowerCase();
    const filtered = cachedUsers.filter(
      (u) =>
        u.username.toLowerCase().includes(q) ||
        (u.email && u.email.toLowerCase().includes(q)) ||
        u.id.toLowerCase().includes(q)
    );
    renderUsers(filtered);
  });

  $('create-user-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const msg = $('cu-msg');
    msg.classList.add('hidden');
    try {
      const res = await api('/api/admin/users', {
        method: 'POST',
        body: JSON.stringify({
          username: $('cu-username').value.trim(),
          password: $('cu-password').value,
          email: $('cu-email').value.trim() || undefined,
          role: $('cu-role').value,
          plan_name: $('cu-plan').value.trim(),
          expiry_days: Number($('cu-days').value),
          data_limit_gb: Number($('cu-limit').value),
          raw_nodes: $('cu-nodes').value.trim() || undefined
        })
      });
      $('create-user-form').reset();
      $('cu-plan').value = 'ZENO Pro 30D';
      $('cu-days').value = '30';
      $('cu-limit').value = '100';
      msg.textContent = res.message;
      msg.className = 'alert success';
      msg.classList.remove('hidden');
      await loadDashboard();
    } catch (err) {
      msg.textContent = err.message;
      msg.className = 'alert error';
      msg.classList.remove('hidden');
    }
  });

  $('close-modal-btn').addEventListener('click', () => $('edit-modal').classList.add('hidden'));

  $('modal-user-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const fb = $('modal-feedback');
    const userId = $('edit-user-id').value;
    try {
      const res = await api(`/api/admin/users/${userId}`, {
        method: 'PUT',
        body: JSON.stringify({
          status: $('edit-status').value,
          role: $('edit-role').value,
          password: $('edit-new-pass').value.trim() || undefined
        })
      });
      fb.textContent = res.message;
      fb.className = 'alert success';
      fb.classList.remove('hidden');
      await loadDashboard();
    } catch (err) {
      fb.textContent = err.message;
      fb.className = 'alert error';
      fb.classList.remove('hidden');
    }
  });

  $('modal-sub-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const fb = $('modal-feedback');
    const userId = $('edit-user-id').value;
    try {
      const res = await api(`/api/admin/subscriptions/${userId}`, {
        method: 'POST',
        body: JSON.stringify({
          plan_name: $('sub-plan-name').value.trim(),
          status: $('sub-state').value,
          extend_days: $('sub-extend-days').value ? Number($('sub-extend-days').value) : undefined,
          expires_at: $('sub-exact-date').value ? new Date($('sub-exact-date').value).toISOString() : undefined,
          data_limit_gb: Number($('sub-limit').value),
          regenerate_token: $('sub-regen-token').checked,
          raw_nodes: $('sub-import-nodes').value.trim() || undefined
        })
      });
      fb.textContent = res.message;
      fb.className = 'alert success';
      fb.classList.remove('hidden');
      await loadDashboard();
    } catch (err) {
      fb.textContent = err.message;
      fb.className = 'alert error';
      fb.classList.remove('hidden');
    }
  });

  document.querySelectorAll('.tab-btn').forEach((btn) => {
    btn.addEventListener('click', () => {
      document.querySelectorAll('.tab-btn').forEach((b) => b.classList.remove('active'));
      document.querySelectorAll('.panel').forEach((p) => p.classList.add('hidden'));
      btn.classList.add('active');
      $(btn.dataset.tab).classList.remove('hidden');
    });
  });

  if (token) loadDashboard();
})();
