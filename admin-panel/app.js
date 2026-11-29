const API_BASE = window.location.origin + "/api";
let token = sessionStorage.getItem("zeno_admin_token") || "";
let currentAdmin = null;
let cachedPlans = [];
let cachedGroups = [];
let cachedUsers = [];
let selectedUserId = null;

function esc(str) {
  return String(str ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function fmtDate(ts) {
  if (!ts) return "Never";
  return new Date(Number(ts)).toLocaleString([], {
    year: "numeric",
    month: "short",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit"
  });
}

function showToast(msg) {
  const el = document.getElementById("toast");
  el.textContent = msg;
  el.classList.remove("hidden");
  clearTimeout(window.__toastTimer);
  window.__toastTimer = setTimeout(() => el.classList.add("hidden"), 2800);
}

async function api(path, options = {}) {
  const headers = { ...(options.headers || {}) };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (options.body && !(options.body instanceof FormData)) {
    headers["Content-Type"] = "application/json";
  }

  const res = await fetch(API_BASE + path, {
    ...options,
    headers,
    body: options.body && typeof options.body !== "string" ? JSON.stringify(options.body) : options.body
  });

  const data = await res.json().catch(() => ({}));
  if (res.status === 401) {
    logout();
    throw new Error(data.error || "Session expired");
  }
  if (!res.ok) {
    throw new Error(data.error || `Request failed (${res.status})`);
  }
  return data;
}

function logout() {
  token = "";
  currentAdmin = null;
  sessionStorage.removeItem("zeno_admin_token");
  document.getElementById("app-view").classList.add("hidden");
  document.getElementById("login-view").classList.remove("hidden");
}

async function initSession() {
  if (!token) return;
  try {
    const me = await api("/admin/me");
    currentAdmin = me.admin;
    document.getElementById("admin-badge").textContent = `${currentAdmin.username} • ${currentAdmin.role}`;
    document.getElementById("login-view").classList.add("hidden");
    document.getElementById("app-view").classList.remove("hidden");
    await refreshAll();
  } catch {
    logout();
  }
}

async function refreshAll() {
  await Promise.all([
    loadDashboard(),
    loadGroups(),
    loadPlans(),
    loadUsers(),
    loadNodes(),
    loadNotifications(),
    loadAuditLogs()
  ]);
}

async function loadDashboard() {
  const { stats, recentActivity } = await api("/admin/dashboard");
  const cards = [
    { label: "Total Users", value: stats.totalUsers },
    { label: "Active Accounts", value: stats.activeUsers },
    { label: "Active Subscriptions", value: stats.activeSubscriptions },
    { label: "Subscription Plans", value: stats.totalPlans },
    { label: "Config Groups", value: stats.totalGroups },
    { label: "Enabled Servers", value: `${stats.enabledNodes}/${stats.totalNodes}` }
  ];

  document.getElementById("stats-grid").innerHTML = cards
    .map(
      (c) => `
      <div class="stat-card">
        <div class="stat-label">${esc(c.label)}</div>
        <div class="stat-value">${esc(c.value)}</div>
      </div>`
    )
    .join("");

  document.getElementById("recent-activity-list").innerHTML =
    recentActivity.length === 0
      ? `<p class="muted">No admin actions recorded yet.</p>`
      : recentActivity
          .map(
            (a) => `
          <div class="item-card">
            <div class="item-top">
              <span class="item-title">${esc(a.action)}</span>
              <span class="pill">${esc(a.admin_username)}</span>
            </div>
            <div class="muted">Target: ${esc(a.target_type)} #${esc(a.target_id)} • ${fmtDate(a.created_at)}</div>
          </div>`
          )
          .join("");
}

async function loadUsers(query = "") {
  const qParam = query ? `?q=${encodeURIComponent(query)}` : "";
  const { users } = await api(`/admin/users${qParam}`);
  cachedUsers = users;

  // Populate notification target dropdown
  const notifSelect = document.getElementById("notif-target-user");
  notifSelect.innerHTML =
    `<option value="">All Users (Global Broadcast)</option>` +
    users
      .map((u) => `<option value="${u.id}">${esc(u.username)} (${esc(u.account_code || "ID:" + u.id)})</option>`)
      .join("");

  const listEl = document.getElementById("users-list");
  if (users.length === 0) {
    listEl.innerHTML = `<p class="muted">No users matched your query.</p>`;
    return;
  }

  listEl.innerHTML = users
    .map((u) => {
      const hasSub = Boolean(u.active_entitlement_id);
      const subBadge = hasSub
        ? `<span class="pill pill-active">${esc(u.active_plan_name || "Active")} • Exp ${fmtDate(u.ent_expires_at)}</span>`
        : `<span class="pill pill-expired">No Active Subscription</span>`;
      const acctBadge =
        u.is_active === 1
          ? `<span class="pill pill-active">Enabled</span>`
          : `<span class="pill pill-revoked">Disabled</span>`;

      return `
        <div class="item-card">
          <div class="item-top">
            <div>
              <div class="item-title">${esc(u.username)} <span class="muted">(${esc(u.account_code || "#" + u.id)})</span></div>
              <div class="muted">Created: ${fmtDate(u.created_at)}</div>
            </div>
            ${acctBadge}
          </div>
          <div>${subBadge}</div>
          <div class="item-actions">
            <button class="btn btn-primary btn-sm" onclick="openUserModal(${u.id})">Manage / Grant Free</button>
            <button class="btn btn-secondary btn-sm" onclick="toggleUserActive(${u.id}, ${u.is_active === 1 ? 0 : 1})">
              ${u.is_active === 1 ? "Disable" : "Enable"}
            </button>
          </div>
        </div>`;
    })
    .join("");
}

window.openUserModal = async function (userId) {
  selectedUserId = userId;
  const data = await api(`/admin/users/${userId}`);
  const { user, activeEntitlement, entitlements } = data;

  document.getElementById("modal-user-title").textContent = user.username;
  document.getElementById("modal-user-sub").textContent = `Account ID: ${user.account_code || "#" + user.id} • Status: ${
    user.is_active === 1 ? "Active" : "Disabled"
  }`;

  const statusBox = document.getElementById("modal-user-status-box");
  if (activeEntitlement) {
    statusBox.innerHTML = `
      <div class="item-top">
        <div>
          <div class="item-title">Active: ${esc(activeEntitlement.plan_name || "ZENO Pass")}</div>
          <div class="muted">Expires: ${fmtDate(activeEntitlement.expires_at)}</div>
          <div class="muted">Note: ${esc(activeEntitlement.grant_reason || "—")}</div>
        </div>
        <span class="pill pill-active">ACTIVE</span>
      </div>
      <div class="item-actions" style="margin-top:10px;">
        <button class="btn btn-success btn-sm" onclick="extendEntitlement(${activeEntitlement.id}, 7)">+7 Days</button>
        <button class="btn btn-success btn-sm" onclick="extendEntitlement(${activeEntitlement.id}, 30)">+30 Days</button>
        <button class="btn btn-danger btn-sm" onclick="revokeEntitlement(${activeEntitlement.id})">Revoke Now</button>
      </div>`;
  } else {
    statusBox.innerHTML = `<div class="muted">This user currently has no active subscription. Use the form below to grant one remotely.</div>`;
  }

  document.getElementById("modal-entitlements-list").innerHTML =
    entitlements.length === 0
      ? `<p class="muted">No subscription history.</p>`
      : entitlements
          .map((e) => {
            const cls = e.status === "active" ? "pill-active" : e.status === "revoked" ? "pill-revoked" : "pill-expired";
            return `
              <div class="item-card">
                <div class="item-top">
                  <span class="item-title">${esc(e.plan_name || "Plan")}</span>
                  <span class="pill ${cls}">${esc(e.status.toUpperCase())}</span>
                </div>
                <div class="muted">Start: ${fmtDate(e.starts_at)} • Exp: ${fmtDate(e.expires_at)}</div>
                ${e.grant_reason ? `<div class="muted">Grant note: ${esc(e.grant_reason)}</div>` : ""}
                ${e.revoked_reason ? `<div class="muted">Revoked: ${esc(e.revoked_reason)}</div>` : ""}
              </div>`;
          })
          .join("");

  document.getElementById("user-modal").classList.remove("hidden");
};

window.toggleUserActive = async function (userId, nextState) {
  if (!confirm(nextState === 1 ? "Enable this user account?" : "Disable this user account?")) return;
  await api(`/admin/users/${userId}`, { method: "PATCH", body: { is_active: Boolean(nextState) } });
  showToast(nextState === 1 ? "User enabled" : "User disabled");
  await refreshAll();
};

window.extendEntitlement = async function (entId, days) {
  if (!confirm(`Extend this subscription by ${days} days?`)) return;
  await api(`/admin/entitlements/${entId}/extend`, { method: "POST", body: { addDays: days } });
  showToast(`Extended by ${days} days`);
  if (selectedUserId) await window.openUserModal(selectedUserId);
  await refreshAll();
};

window.revokeEntitlement = async function (entId) {
  const reason = prompt("Reason for revoking subscription:", "Revoked by administrator");
  if (reason === null) return;
  await api(`/admin/entitlements/${entId}/revoke`, { method: "POST", body: { reason } });
  showToast("Subscription revoked");
  if (selectedUserId) await window.openUserModal(selectedUserId);
  await refreshAll();
};

async function loadGroups() {
  const { groups } = await api("/admin/groups");
  cachedGroups = groups;

  const nodeGroupSelect = document.getElementById("node-group-select");
  nodeGroupSelect.innerHTML = groups
    .map((g) => `<option value="${g.id}">${esc(g.name)} (${g.node_count} nodes)</option>`)
    .join("");

  document.getElementById("plan-groups-checkboxes").innerHTML = groups
    .map(
      (g) => `
      <label class="chip-check">
        <input type="checkbox" value="${g.id}" checked />
        <span>${esc(g.name)}</span>
      </label>`
    )
    .join("");

  document.getElementById("groups-list").innerHTML = groups
    .map(
      (g) => `
      <div class="item-card">
        <div class="item-top">
          <div>
            <div class="item-title">${esc(g.name)}</div>
            <div class="muted">${esc(g.description || "No description")}</div>
          </div>
          <span class="pill">${g.node_count} Servers</span>
        </div>
      </div>`
    )
    .join("");
}

async function loadPlans() {
  const { plans } = await api("/admin/plans");
  cachedPlans = plans;

  const optionsHtml = plans
    .map((p) => `<option value="${p.id}">${esc(p.name)} (${p.default_duration_days}d default)</option>`)
    .join("");

  document.getElementById("new-user-plan").innerHTML = optionsHtml;
  document.getElementById("grant-plan-select").innerHTML = optionsHtml;

  document.getElementById("plans-list").innerHTML = plans
    .map(
      (p) => `
      <div class="item-card">
        <div class="item-top">
          <div>
            <div class="item-title">${esc(p.name)}</div>
            <div class="muted">${esc(p.description || "")}</div>
          </div>
          <span class="pill">${p.default_duration_days} Days</span>
        </div>
        <div class="muted">Groups: ${
          p.groups.length > 0 ? p.groups.map((g) => esc(g.name)).join(", ") : "None assigned"
        }</div>
      </div>`
    )
    .join("");
}

async function loadNodes() {
  const { nodes } = await api("/admin/nodes");
  const listEl = document.getElementById("nodes-list");
  if (nodes.length === 0) {
    listEl.innerHTML = `<p class="muted">No VPN server configurations added yet.</p>`;
    return;
  }

  listEl.innerHTML = nodes
    .map(
      (n) => `
      <div class="item-card">
        <div class="item-top">
          <div>
            <div class="item-title">${esc(n.name)} <span class="pill">${esc(n.protocol)}</span></div>
            <div class="muted">Group: ${esc(n.group_name || "Unassigned")}</div>
          </div>
          <span class="pill ${n.is_enabled === 1 ? "pill-active" : "pill-revoked"}">
            ${n.is_enabled === 1 ? "Enabled" : "Disabled"}
          </span>
        </div>
        <div class="item-actions">
          <button class="btn btn-secondary btn-sm" onclick="toggleNode(${n.id}, ${n.is_enabled === 1 ? 0 : 1})">
            ${n.is_enabled === 1 ? "Disable" : "Enable"}
          </button>
          <button class="btn btn-danger btn-sm" onclick="deleteNode(${n.id})">Delete</button>
        </div>
      </div>`
    )
    .join("");
}

window.toggleNode = async function (id, nextEnabled) {
  await api(`/admin/nodes/${id}`, { method: "PATCH", body: { is_enabled: Boolean(nextEnabled) } });
  showToast(nextEnabled ? "Server enabled" : "Server disabled");
  await refreshAll();
};

window.deleteNode = async function (id) {
  if (!confirm("Delete this server configuration permanently?")) return;
  await api(`/admin/nodes/${id}`, { method: "DELETE" });
  showToast("Server deleted");
  await refreshAll();
};

async function loadNotifications() {
  const { notifications } = await api("/admin/notifications");
  document.getElementById("notifications-list").innerHTML =
    notifications.length === 0
      ? `<p class="muted">No notifications sent yet.</p>`
      : notifications
          .map(
            (n) => `
          <div class="item-card">
            <div class="item-top">
              <span class="item-title">${esc(n.title)}</span>
              <span class="pill">${n.user_id ? esc(n.target_username || "User #" + n.user_id) : "ALL USERS"}</span>
            </div>
            <div class="muted">${esc(n.message)}</div>
            <div class="muted">${fmtDate(n.created_at)}</div>
          </div>`
          )
          .join("");
}

async function loadAuditLogs() {
  const { logs } = await api("/admin/audit-logs?limit=40");
  document.getElementById("audit-logs-list").innerHTML =
    logs.length === 0
      ? `<p class="muted">No audit entries.</p>`
      : logs
          .map(
            (l) => `
          <div class="item-card">
            <div class="item-top">
              <span class="item-title">${esc(l.action)}</span>
              <span class="pill">${esc(l.admin_username)}</span>
            </div>
            <div class="muted">${esc(l.target_type)} #${esc(l.target_id)} • IP: ${esc(l.ip_address || "n/a")}</div>
            <div class="muted">${fmtDate(l.created_at)}</div>
          </div>`
          )
          .join("");
}

// EVENT LISTENERS
document.getElementById("login-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const errEl = document.getElementById("login-error");
  errEl.classList.add("hidden");
  try {
    const username = document.getElementById("login-username").value.trim();
    const password = document.getElementById("login-password").value;
    const res = await api("/admin/login", { method: "POST", body: { username, password } });
    token = res.token;
    sessionStorage.setItem("zeno_admin_token", token);
    await initSession();
  } catch (err) {
    errEl.textContent = err.message;
    errEl.classList.remove("hidden");
  }
});

document.getElementById("logout-btn").addEventListener("click", logout);
document.getElementById("refresh-all-btn").addEventListener("click", async () => {
  await refreshAll();
  showToast("Dashboard refreshed");
});

document.querySelectorAll(".nav-tab").forEach((btn) => {
  btn.addEventListener("click", () => {
    document.querySelectorAll(".nav-tab").forEach((b) => b.classList.remove("active"));
    document.querySelectorAll(".tab-panel").forEach((p) => p.classList.add("hidden"));
    btn.classList.add("active");
    document.getElementById(`tab-${btn.dataset.tab}`).classList.remove("hidden");
  });
});

document.getElementById("toggle-create-user-btn").addEventListener("click", () => {
  document.getElementById("create-user-form").classList.toggle("hidden");
});

document.getElementById("create-user-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    await api("/admin/users", {
      method: "POST",
      body: {
        username: document.getElementById("new-user-name").value.trim(),
        durationDays: Number(document.getElementById("new-user-days").value),
        planId: Number(document.getElementById("new-user-plan").value),
        reason: document.getElementById("new-user-reason").value.trim()
      }
    });
    e.target.reset();
    e.target.classList.add("hidden");
    showToast("User created");
    await refreshAll();
  } catch (err) {
    showToast(err.message);
  }
});

document.getElementById("user-search-btn").addEventListener("click", () => {
  loadUsers(document.getElementById("user-search-input").value.trim());
});

document.querySelectorAll(".preset-btn").forEach((btn) => {
  btn.addEventListener("click", () => {
    document.querySelectorAll(".preset-btn").forEach((b) => b.classList.remove("active"));
    btn.classList.add("active");
    document.getElementById("grant-days").value = btn.dataset.days;
  });
});

document.getElementById("grant-sub-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!selectedUserId) return;
  const durationDays = Number(document.getElementById("grant-days").value);
  const planId = Number(document.getElementById("grant-plan-select").value);
  const reason = document.getElementById("grant-reason").value.trim();

  if (!confirm(`Confirm granting ${durationDays} day(s) of free subscription to this user?`)) return;

  try {
    await api(`/admin/users/${selectedUserId}/grant`, {
      method: "POST",
      body: { durationDays, planId, reason }
    });
    showToast(`Granted ${durationDays} day(s) subscription!`);
    await window.openUserModal(selectedUserId);
    await refreshAll();
  } catch (err) {
    showToast(err.message);
  }
});

document.getElementById("close-user-modal").addEventListener("click", () => {
  document.getElementById("user-modal").classList.add("hidden");
});

document.getElementById("create-group-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    await api("/admin/groups", {
      method: "POST",
      body: {
        name: document.getElementById("group-name").value.trim(),
        description: document.getElementById("group-desc").value.trim()
      }
    });
    e.target.reset();
    showToast("Configuration group created");
    await refreshAll();
  } catch (err) {
    showToast(err.message);
  }
});

document.getElementById("create-plan-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const groupIds = Array.from(document.querySelectorAll("#plan-groups-checkboxes input:checked")).map((c) =>
    Number(c.value)
  );
  try {
    await api("/admin/plans", {
      method: "POST",
      body: {
        name: document.getElementById("plan-name").value.trim(),
        defaultDurationDays: Number(document.getElementById("plan-days").value),
        description: document.getElementById("plan-desc").value.trim(),
        groupIds
      }
    });
    e.target.reset();
    showToast("Subscription plan created");
    await refreshAll();
  } catch (err) {
    showToast(err.message);
  }
});

document.getElementById("create-node-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    await api("/admin/nodes", {
      method: "POST",
      body: {
        name: document.getElementById("node-name").value.trim(),
        groupId: Number(document.getElementById("node-group-select").value),
        uri: document.getElementById("node-uri").value.trim()
      }
    });
    e.target.reset();
    showToast("Server configuration added");
    await refreshAll();
  } catch (err) {
    showToast(err.message);
  }
});

document.getElementById("send-notif-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const userIdVal = document.getElementById("notif-target-user").value;
  try {
    await api("/admin/notifications", {
      method: "POST",
      body: {
        userId: userIdVal ? Number(userIdVal) : null,
        title: document.getElementById("notif-title").value.trim(),
        message: document.getElementById("notif-message").value.trim()
      }
    });
    e.target.reset();
    showToast("Notification sent");
    await refreshAll();
  } catch (err) {
    showToast(err.message);
  }
});

document.getElementById("open-password-btn").addEventListener("click", () => {
  document.getElementById("password-modal").classList.remove("hidden");
});
document.getElementById("close-password-modal").addEventListener("click", () => {
  document.getElementById("password-modal").classList.add("hidden");
});
document.getElementById("change-password-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    await api("/admin/change-password", {
      method: "POST",
      body: {
        currentPassword: document.getElementById("cur-pass").value,
        newPassword: document.getElementById("new-pass").value
      }
    });
    e.target.reset();
    document.getElementById("password-modal").classList.add("hidden");
    showToast("Password updated");
  } catch (err) {
    showToast(err.message);
  }
});

initSession();
