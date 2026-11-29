const autoOrigin = window.location.origin.startsWith("http") ? window.location.origin : "http://127.0.0.1:8080";
let apiBase = localStorage.getItem("zeno_api_base") || autoOrigin;
let authToken = sessionStorage.getItem("zeno_admin_jwt") || "";

const el = (id) => document.getElementById(id);
el("apiBaseInput").value = apiBase;

function showToast(message) {
  const box = el("toastBox");
  box.textContent = message;
  box.classList.remove("hidden");
  clearTimeout(window.__toastTimer);
  window.__toastTimer = setTimeout(() => box.classList.add("hidden"), 4000);
}

async function apiRequest(path, options = {}) {
  const headers = {
    "Content-Type": "application/json",
    ...(authToken ? { Authorization: "Bearer " + authToken } : {}),
    ...(options.headers || {})
  };
  const res = await fetch(apiBase + path, { ...options, headers });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    if (res.status === 401) logout();
    throw new Error(data.error || "Request failed (" + res.status + ")");
  }
  return data;
}

function setAuthenticated(isAuthed) {
  el("loginSection").classList.toggle("hidden", isAuthed);
  el("dashboardSection").classList.toggle("hidden", !isAuthed);
  el("logoutBtn").classList.toggle("hidden", !isAuthed);
}

function logout() {
  authToken = "";
  sessionStorage.removeItem("zeno_admin_jwt");
  setAuthenticated(false);
}

function escapeHtml(str) {
  return String(str)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll("\"", "&quot;");
}

async function refreshAll() {
  try {
    const [stats, usersData, nodesData, annData] = await Promise.all([
      apiRequest("/api/admin/stats"),
      apiRequest("/api/admin/users"),
      apiRequest("/api/admin/nodes"),
      apiRequest("/api/announcement")
    ]);

    el("statTotalUsers").textContent = stats.totalUsers;
    el("statActiveUsers").textContent = stats.activeUsers;
    el("statTotalNodes").textContent = stats.totalNodes;
    el("statEnabledNodes").textContent = stats.enabledNodes;

    el("announceTitle").value = annData.title || "";
    el("announceBody").value = annData.message || "";
    el("currentAnnouncePreview").textContent = annData.message
      ? "Live App Banner: " + (annData.title ? annData.title + " — " : "") + annData.message
      : "No active banner pushed to ZENO VPN app.";

    renderUsers(usersData.users || []);
    renderNodes(nodesData.nodes || []);
  } catch (err) {
    showToast(err.message);
  }
}

function renderUsers(users) {
  const container = el("usersList");
  container.innerHTML = "";
  if (!users.length) {
    container.innerHTML = "<div class=\"item-sub\">No subscription users yet. Generate one above!</div>";
    return;
  }
  for (const u of users) {
    const subUrl = apiBase + "/sub/" + u.sub_token;
    const deepLink = "zeno://import?name=" + encodeURIComponent(u.username) + "&url=" + encodeURIComponent(subUrl);
    const expText = u.expires_at ? new Date(u.expires_at).toLocaleDateString() : "Unlimited";
    const gbText = u.data_limit_bytes > 0 ? Math.round(u.data_limit_bytes / (1024 ** 3)) + " GB" : "Unlimited";
    const row = document.createElement("div");
    row.className = "item-row";
    row.innerHTML =
      "<div class=\"item-meta\">" +
      "<div class=\"item-title\">" + escapeHtml(u.username) +
      " <span class=\"pill " + (u.is_active ? "pill-on" : "pill-off") + "\">" + (u.is_active ? "ACTIVE" : "DISABLED") + "</span></div>" +
      "<div class=\"item-sub\">Expires: " + expText + " • Quota: " + gbText + "</div>" +
      "<div class=\"item-sub\">" + escapeHtml(subUrl) + "</div></div>" +
      "<div class=\"actions\">" +
      "<button class=\"btn-primary\" data-action=\"share\" data-user=\"" + escapeHtml(u.username) + "\" data-exp=\"" + expText + "\" data-gb=\"" + gbText + "\" data-url=\"" + escapeHtml(subUrl) + "\" data-deep=\"" + escapeHtml(deepLink) + "\">Share Invite</button>" +
      "<button class=\"btn-secondary\" data-action=\"qr\" data-user=\"" + escapeHtml(u.username) + "\" data-url=\"" + escapeHtml(subUrl) + "\">QR</button>" +
      "<button class=\"btn-secondary\" data-action=\"copy\" data-url=\"" + escapeHtml(subUrl) + "\">Copy Link</button>" +
      "<button class=\"btn-secondary\" data-action=\"toggle\" data-id=\"" + u.id + "\" data-active=\"" + (u.is_active ? 0 : 1) + "\">" + (u.is_active ? "Disable" : "Enable") + "</button>" +
      "<button class=\"btn-danger\" data-action=\"delete\" data-id=\"" + u.id + "\">Delete</button></div>";
    container.appendChild(row);
  }
}

function renderNodes(nodes) {
  const container = el("nodesList");
  container.innerHTML = "";
  if (!nodes.length) {
    container.innerHTML = "<div class=\"item-sub\">No VPN nodes configured yet.</div>";
    return;
  }
  for (const n of nodes) {
    const row = document.createElement("div");
    row.className = "item-row";
    row.innerHTML =
      "<div class=\"item-meta\">" +
      "<div class=\"item-title\">" + escapeHtml(n.name) +
      " <span class=\"pill " + (n.is_enabled ? "pill-on" : "pill-off") + "\">" + escapeHtml(n.protocol) + "</span></div>" +
      "<div class=\"item-sub\">" + escapeHtml(n.uri.slice(0, 72)) + (n.uri.length > 72 ? "..." : "") + "</div></div>" +
      "<div class=\"actions\">" +
      "<button class=\"btn-secondary\" data-node-action=\"toggle\" data-id=\"" + n.id + "\" data-enabled=\"" + (n.is_enabled ? 0 : 1) + "\">" + (n.is_enabled ? "Disable" : "Enable") + "</button>" +
      "<button class=\"btn-danger\" data-node-action=\"delete\" data-id=\"" + n.id + "\">Delete</button></div>";
    container.appendChild(row);
  }
}

document.querySelectorAll("[data-preset-days]").forEach((btn) => {
  btn.addEventListener("click", () => {
    el("newExpiresDays").value = btn.dataset.presetDays;
    el("newDataGb").value = btn.dataset.presetGb;
    showToast("Preset selected: " + btn.textContent);
  });
});

el("closeQrBtn").addEventListener("click", () => el("qrModal").classList.add("hidden"));

el("sendAnnounceBtn").addEventListener("click", async () => {
  try {
    await apiRequest("/api/admin/announcement", {
      method: "POST",
      body: JSON.stringify({
        title: el("announceTitle").value.trim(),
        message: el("announceBody").value.trim()
      })
    });
    showToast("Broadcast pushed to ZENO VPN app!");
    await refreshAll();
  } catch (err) {
    showToast(err.message);
  }
});

el("loginBtn").addEventListener("click", async () => {
  apiBase = el("apiBaseInput").value.trim().replace(/\/+$/, "");
  localStorage.setItem("zeno_api_base", apiBase);
  try {
    const data = await apiRequest("/api/admin/login", {
      method: "POST",
      body: JSON.stringify({
        username: el("usernameInput").value.trim(),
        password: el("passwordInput").value
      })
    });
    authToken = data.token;
    sessionStorage.setItem("zeno_admin_jwt", authToken);
    el("passwordInput").value = "";
    setAuthenticated(true);
    showToast("Signed in as " + data.username);
    await refreshAll();
  } catch (err) {
    showToast(err.message);
  }
});

el("logoutBtn").addEventListener("click", () => {
  logout();
  showToast("Signed out");
});

el("createUserBtn").addEventListener("click", async () => {
  const username = el("newUsername").value.trim() || ("free_" + Math.floor(1000 + Math.random() * 9000));
  try {
    const res = await apiRequest("/api/admin/users", {
      method: "POST",
      body: JSON.stringify({
        username,
        expiresDays: Number(el("newExpiresDays").value || 0),
        dataLimitGb: Number(el("newDataGb").value || 0)
      })
    });
    el("newUsername").value = "";
    const subUrl = apiBase + "/sub/" + res.user.sub_token;
    await navigator.clipboard.writeText(subUrl).catch(() => {});
    showToast("Free subscription created & URL copied!");
    await refreshAll();
  } catch (err) {
    showToast(err.message);
  }
});

el("createNodeBtn").addEventListener("click", async () => {
  try {
    await apiRequest("/api/admin/nodes", {
      method: "POST",
      body: JSON.stringify({
        name: el("newNodeName").value.trim(),
        uri: el("newNodeUri").value.trim()
      })
    });
    el("newNodeName").value = "";
    el("newNodeUri").value = "";
    showToast("VPN node added");
    await refreshAll();
  } catch (err) {
    showToast(err.message);
  }
});

el("usersList").addEventListener("click", async (e) => {
  const btn = e.target.closest("button");
  if (!btn) return;
  const action = btn.dataset.action;
  try {
    if (action === "copy") {
      await navigator.clipboard.writeText(btn.dataset.url);
      showToast("Subscription URL copied!");
    } else if (action === "share") {
      const invite = [
        "ZENO VPN — Free Subscription",
        "User: " + btn.dataset.user,
        "Expires: " + btn.dataset.exp + " | Quota: " + btn.dataset.gb,
        "Subscription URL: " + btn.dataset.url,
        "App Import Link: " + btn.dataset.deep
      ].join("\n");
      await navigator.clipboard.writeText(invite);
      showToast("Formatted invite + deep link copied!");
    } else if (action === "qr") {
      el("qrModalTitle").textContent = "QR: " + btn.dataset.user;
      el("qrModalUrl").textContent = btn.dataset.url;
      el("qrModalImg").src = "https://api.qrserver.com/v1/create-qr-code/?size=260x260&data=" + encodeURIComponent(btn.dataset.url);
      el("qrModal").classList.remove("hidden");
    } else if (action === "toggle") {
      await apiRequest("/api/admin/users/" + btn.dataset.id, {
        method: "PATCH",
        body: JSON.stringify({ is_active: Number(btn.dataset.active) })
      });
      await refreshAll();
    } else if (action === "delete") {
      await apiRequest("/api/admin/users/" + btn.dataset.id, { method: "DELETE" });
      showToast("User deleted");
      await refreshAll();
    }
  } catch (err) {
    showToast(err.message);
  }
});

el("nodesList").addEventListener("click", async (e) => {
  const btn = e.target.closest("button");
  if (!btn) return;
  const action = btn.dataset.nodeAction;
  try {
    if (action === "toggle") {
      await apiRequest("/api/admin/nodes/" + btn.dataset.id, {
        method: "PATCH",
        body: JSON.stringify({ is_enabled: Number(btn.dataset.enabled) })
      });
      await refreshAll();
    } else if (action === "delete") {
      await apiRequest("/api/admin/nodes/" + btn.dataset.id, { method: "DELETE" });
      showToast("Node deleted");
      await refreshAll();
    }
  } catch (err) {
    showToast(err.message);
  }
});

if (authToken) {
  setAuthenticated(true);
  refreshAll();
}
