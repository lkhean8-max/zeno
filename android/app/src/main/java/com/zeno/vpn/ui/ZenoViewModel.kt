package com.zeno.vpn.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zeno.vpn.data.local.ZenoStorage
import com.zeno.vpn.data.model.*
import com.zeno.vpn.data.repository.SubscriptionRepository
import com.zeno.vpn.util.ConfigParser
import com.zeno.vpn.util.LatencyTester
import com.zeno.vpn.vpn.VpnRuntimeState
import com.zeno.vpn.vpn.ZenoVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ZenoUiState(
    val connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val servers: List<ServerProfile> = emptyList(),
    val selectedServerId: String? = null,
    val subscriptions: List<SubscriptionItem> = emptyList(),
    val durationSeconds: Long = 0L,
    val trafficStats: VpnTrafficStats = VpnTrafficStats(),
    val settings: AppSettings = AppSettings(),
    val isRefreshingSubs: Boolean = false,
    val isTestingLatency: Boolean = false,
    val errorMessage: String? = null,
    val importFeedback: String? = null
) {
    val selectedServer: ServerProfile?
        get() = servers.find { it.id == selectedServerId } ?: servers.firstOrNull()
}

class ZenoViewModel(application: Application) : AndroidViewModel(application) {

    private val storage = ZenoStorage(application.applicationContext)
    private val subscriptionRepo = SubscriptionRepository()

    private val _uiState = MutableStateFlow(
        ZenoUiState(
            servers = storage.getServers(),
            selectedServerId = storage.getSelectedServerId(),
            subscriptions = storage.getSubscriptions(),
            settings = storage.getSettings()
        )
    )
    val uiState: StateFlow<ZenoUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            VpnRuntimeState.snapshot.collect { snap ->
                val latestSelected = storage.getSelectedServerId()
                _uiState.update {
                    it.copy(
                        connectionStatus = snap.status,
                        selectedServerId = snap.activeServerId ?: latestSelected ?: it.selectedServerId,
                        durationSeconds = snap.durationSeconds,
                        trafficStats = snap.trafficStats,
                        errorMessage = snap.lastError ?: it.errorMessage
                    )
                }
            }
        }
    }

    fun selectServer(server: ServerProfile) {
        val prevSelectedId = _uiState.value.selectedServerId
        storage.saveSelectedServerId(server.id)
        _uiState.update { it.copy(selectedServerId = server.id, errorMessage = null) }

        val status = _uiState.value.connectionStatus
        if (prevSelectedId != server.id &&
            (status == ConnectionStatus.CONNECTED || status == ConnectionStatus.CONNECTING)
        ) {
            dispatchConnectIntent(server.id)
        }
    }

    fun toggleServerLock(serverId: String) {
        val updated = _uiState.value.servers.map { srv ->
            if (srv.id == serverId && !srv.isLocked) srv.copy(isLocked = true) else srv
        }
        storage.saveServers(updated)
        _uiState.update { it.copy(servers = updated) }
    }

    fun addServers(newProfiles: List<ServerProfile>) {
        if (newProfiles.isEmpty()) return
        val updated = _uiState.value.servers + newProfiles
        val selectedId = _uiState.value.selectedServerId ?: newProfiles.first().id
        storage.saveServers(updated)
        storage.saveSelectedServerId(selectedId)
        _uiState.update {
            it.copy(
                servers = updated,
                selectedServerId = selectedId,
                errorMessage = null
            )
        }
    }

    fun deleteServer(serverId: String) {
        val updated = _uiState.value.servers.filterNot { it.id == serverId }
        val nextSelected = if (_uiState.value.selectedServerId == serverId) {
            updated.firstOrNull()?.id
        } else {
            _uiState.value.selectedServerId
        }
        storage.saveServers(updated)
        storage.saveSelectedServerId(nextSelected)
        _uiState.update {
            it.copy(
                servers = updated,
                selectedServerId = nextSelected
            )
        }
    }

    fun testAllServerLatency() {
        val currentServers = _uiState.value.servers
        if (currentServers.isEmpty() || _uiState.value.isTestingLatency) return

        viewModelScope.launch {
            _uiState.update { it.copy(isTestingLatency = true) }
            val results = currentServers.map { profile ->
                async(Dispatchers.IO) {
                    val ping = LatencyTester.measureTcpLatency(profile.address, profile.port)
                    profile.copy(latencyMs = ping)
                }
            }.awaitAll()

            storage.saveServers(results)
            _uiState.update {
                it.copy(
                    servers = results,
                    isTestingLatency = false
                )
            }
        }
    }

    private fun dispatchConnectIntent(serverId: String) {
        val app = getApplication<Application>()
        val intent = Intent(app, ZenoVpnService::class.java).apply {
            action = ZenoVpnService.ACTION_CONNECT
            putExtra(ZenoVpnService.EXTRA_SERVER_ID, serverId)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            app.startForegroundService(intent)
        } else {
            app.startService(intent)
        }
    }

    fun startVpnConnection() {
        val server = _uiState.value.selectedServer
        if (server == null) {
            setError("Select or import a server before connecting.")
            return
        }
        setError(null)
        dispatchConnectIntent(server.id)
    }

    fun stopVpnConnection() {
        val app = getApplication<Application>()
        val intent = Intent(app, ZenoVpnService::class.java).apply {
            action = ZenoVpnService.ACTION_DISCONNECT
        }
        app.startService(intent)
    }

    fun setError(message: String?) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    fun updateSettings(newSettings: AppSettings) {
        storage.saveSettings(newSettings)
        _uiState.update { it.copy(settings = newSettings) }
    }

    fun importRawText(rawText: String, lockImported: Boolean = false) {
        val autoLock = lockImported || rawText.contains("#LOCKED", ignoreCase = true) || rawText.contains("\"isLocked\":true", ignoreCase = true) || rawText.contains("\"isLocked\": true", ignoreCase = true)
        val parsed = ConfigParser.parseBatch(rawText).profiles.map { it.copy(isLocked = autoLock) }
        if (parsed.isEmpty()) {
            _uiState.update {
                it.copy(importFeedback = "No valid VLESS, VMess, Trojan, Shadowsocks, or WireGuard links found.")
            }
            return
        }
        addServers(parsed)
        val lockNote = if (lockImported) " (Locked — sharing & QR disabled)" else ""
        _uiState.update {
            it.copy(importFeedback = "Imported ${parsed.size} server configuration(s)$lockNote.")
        }
    }

    fun importFileUri(uri: Uri, lockImported: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val app = getApplication<Application>()
                val content = app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                if (content.isNullOrBlank()) {
                    _uiState.update { it.copy(importFeedback = "Selected file is empty or unreadable.") }
                    return@launch
                }
                val autoLock = lockImported || content.contains("#LOCKED", ignoreCase = true) || content.contains("\"isLocked\":true", ignoreCase = true) || content.contains("\"isLocked\": true", ignoreCase = true)
                val parsed = ConfigParser.parseBatch(content).profiles.map { it.copy(isLocked = autoLock) }
                if (parsed.isEmpty()) {
                    _uiState.update { it.copy(importFeedback = "No supported configurations found inside file.") }
                } else {
                    addServers(parsed)
                    val lockNote = if (lockImported) " (Locked — sharing & QR disabled)" else ""
                    _uiState.update {
                        it.copy(importFeedback = "Imported ${parsed.size} node(s) from file$lockNote.")
                    }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(importFeedback = "Failed to read file: ${e.message}") }
            }
        }
    }

    fun addSubscription(name: String, url: String, isLocked: Boolean = false) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return
        val newItem = SubscriptionItem(
            name = name.ifBlank { "Subscription ${_uiState.value.subscriptions.size + 1}" },
            url = cleanUrl,
            isLocked = isLocked
        )
        val updated = _uiState.value.subscriptions + newItem
        storage.saveSubscriptions(updated)
        _uiState.update { it.copy(subscriptions = updated) }
        refreshSubscription(newItem.id)
    }

    fun toggleSubscriptionLock(subId: String) {
        val currentSub = _uiState.value.subscriptions.find { it.id == subId } ?: return
        if (currentSub.isLocked) return
        val nextLocked = true

        val updatedSubs = _uiState.value.subscriptions.map {
            if (it.id == subId) it.copy(isLocked = nextLocked) else it
        }
        val updatedServers = _uiState.value.servers.map {
            if (it.subscriptionId == subId) it.copy(isLocked = nextLocked) else it
        }
        storage.saveSubscriptions(updatedSubs)
        storage.saveServers(updatedServers)
        _uiState.update { it.copy(subscriptions = updatedSubs, servers = updatedServers) }
    }

    fun refreshSubscription(id: String) {
        val target = _uiState.value.subscriptions.find { it.id == id } ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingSubs = true) }
            val result = subscriptionRepo.fetchAndParse(target)
            val updatedSub = target.copy(
                serverCount = if (result.error == null) result.parsedServers.size else target.serverCount,
                lastUpdatedAt = if (result.error == null) System.currentTimeMillis() else target.lastUpdatedAt,
                lastError = result.error
            )
            val updatedSubs = _uiState.value.subscriptions.map { if (it.id == id) updatedSub else it }
            val lockedServers: List<ServerProfile> = result.parsedServers.map { srv: ServerProfile -> srv.copy(isLocked = target.isLocked) }
            val updatedServers = if (lockedServers.isNotEmpty()) {
                _uiState.value.servers.filterNot { it.subscriptionId == id } + lockedServers
            } else {
                _uiState.value.servers
            }
            val nextSelectedId = if (updatedServers.any { it.id == _uiState.value.selectedServerId }) {
                _uiState.value.selectedServerId
            } else {
                updatedServers.firstOrNull()?.id
            }

            storage.saveSubscriptions(updatedSubs)
            storage.saveServers(updatedServers)
            storage.saveSelectedServerId(nextSelectedId)

            _uiState.update {
                it.copy(
                    subscriptions = updatedSubs,
                    servers = updatedServers,
                    selectedServerId = nextSelectedId,
                    isRefreshingSubs = false
                )
            }
        }
    }

    fun refreshAllSubscriptions() {
        val subs = _uiState.value.subscriptions
        if (subs.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingSubs = true) }
            var workingSubs = _uiState.value.subscriptions
            var workingServers = _uiState.value.servers

            for (sub in subs) {
                val result = subscriptionRepo.fetchAndParse(sub)
                val updatedSub = sub.copy(
                    serverCount = if (result.error == null) result.parsedServers.size else sub.serverCount,
                    lastUpdatedAt = if (result.error == null) System.currentTimeMillis() else sub.lastUpdatedAt,
                    lastError = result.error
                )
                workingSubs = workingSubs.map { if (it.id == sub.id) updatedSub else it }
                if (result.parsedServers.isNotEmpty()) {
                    val lockedServers: List<ServerProfile> = result.parsedServers.map { srv: ServerProfile -> srv.copy(isLocked = sub.isLocked) }
                    workingServers = workingServers.filterNot { it.subscriptionId == sub.id } + lockedServers
                }
            }

            val nextSelectedId = if (workingServers.any { it.id == _uiState.value.selectedServerId }) {
                _uiState.value.selectedServerId
            } else {
                workingServers.firstOrNull()?.id
            }

            storage.saveSubscriptions(workingSubs)
            storage.saveServers(workingServers)
            storage.saveSelectedServerId(nextSelectedId)

            _uiState.update {
                it.copy(
                    subscriptions = workingSubs,
                    servers = workingServers,
                    selectedServerId = nextSelectedId,
                    isRefreshingSubs = false
                )
            }
        }
    }

    fun deleteSubscription(id: String) {
        val updatedSubs = _uiState.value.subscriptions.filterNot { it.id == id }
        val updatedServers = _uiState.value.servers.filterNot { it.subscriptionId == id }
        val nextSelectedId = if (updatedServers.any { it.id == _uiState.value.selectedServerId }) {
            _uiState.value.selectedServerId
        } else {
            updatedServers.firstOrNull()?.id
        }
        storage.saveSubscriptions(updatedSubs)
        storage.saveServers(updatedServers)
        storage.saveSelectedServerId(nextSelectedId)
        _uiState.update {
            it.copy(
                subscriptions = updatedSubs,
                servers = updatedServers,
                selectedServerId = nextSelectedId
            )
        }
    }
}
