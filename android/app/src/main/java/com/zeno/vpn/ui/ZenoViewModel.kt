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
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader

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
        get() = servers.find { it.id == selectedServerId }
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
                _uiState.update {
                    it.copy(
                        connectionStatus = snap.status,
                        durationSeconds = snap.durationSeconds,
                        trafficStats = snap.trafficStats,
                        errorMessage = snap.lastError ?: it.errorMessage
                    )
                }
            }
        }
    }

    fun selectServer(server: ServerProfile) {
        storage.saveSelectedServerId(server.id)
        _uiState.update { it.copy(selectedServerId = server.id, errorMessage = null) }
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
        val newSelectedId = if (_uiState.value.selectedServerId == serverId) {
            updated.firstOrNull()?.id
        } else {
            _uiState.value.selectedServerId
        }
        storage.saveServers(updated)
        storage.saveSelectedServerId(newSelectedId)
        _uiState.update {
            it.copy(servers = updated, selectedServerId = newSelectedId)
        }
    }

    fun testAllServerLatency() {
        val currentServers = _uiState.value.servers
        if (currentServers.isEmpty() || _uiState.value.isTestingLatency) return

        viewModelScope.launch {
            _uiState.update { it.copy(isTestingLatency = true) }
            val tested = currentServers.map { server ->
                async {
                    val latency = LatencyTester.measureTcpLatency(server.address, server.port)
                    server.copy(latencyMs = latency)
                }
            }.awaitAll()
            storage.saveServers(tested)
            _uiState.update { it.copy(servers = tested, isTestingLatency = false) }
        }
    }

    fun startVpnConnection() {
        val server = _uiState.value.selectedServer
        if (server == null) {
            setError("Select or import a server before connecting.")
            return
        }
        VpnRuntimeState.clearError()
        val app = getApplication<Application>()
        val intent = Intent(app, ZenoVpnService::class.java).apply {
            action = ZenoVpnService.ACTION_CONNECT
            putExtra(ZenoVpnService.EXTRA_SERVER_ID, server.id)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            app.startForegroundService(intent)
        } else {
            app.startService(intent)
        }
    }

    fun stopVpnConnection() {
        val app = getApplication<Application>()
        val intent = Intent(app, ZenoVpnService::class.java).apply {
            action = ZenoVpnService.ACTION_DISCONNECT
        }
        app.startService(intent)
    }

    fun updateSettings(newSettings: AppSettings) {
        storage.saveSettings(newSettings)
        _uiState.update { it.copy(settings = newSettings) }
    }

    fun setError(message: String?) {
        if (message == null) VpnRuntimeState.clearError()
        _uiState.update { it.copy(errorMessage = message) }
    }

    fun setImportFeedback(message: String?) {
        _uiState.update { it.copy(importFeedback = message) }
    }

    fun importRawText(raw: String) {
        val result = ConfigParser.parseBatch(raw)
        if (result.profiles.isNotEmpty()) {
            addServers(result.profiles)
            val errSuffix = if (result.errors.isNotEmpty()) {
                " (${result.errors.size} line(s) skipped)"
            } else {
                ""
            }
            setImportFeedback("Imported ${result.profiles.size} configuration(s) successfully.$errSuffix")
        } else {
            val firstError = result.errors.firstOrNull() ?: "No valid proxy configurations found."
            setImportFeedback("Import failed: $firstError")
        }
    }

    fun importFileUri(uri: Uri) {
        viewModelScope.launch {
            val content = withContext(Dispatchers.IO) {
                try {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { stream ->
                        BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
                    }
                } catch (_: Exception) {
                    null
                }
            }
            if (content.isNullOrBlank()) {
                setImportFeedback("Could not read selected file or file is empty.")
            } else {
                importRawText(content)
            }
        }
    }

    fun addSubscription(name: String, url: String) {
        val newSub = SubscriptionItem(name = name.trim(), url = url.trim())
        val updatedSubs = _uiState.value.subscriptions + newSub
        storage.saveSubscriptions(updatedSubs)
        _uiState.update { it.copy(subscriptions = updatedSubs) }
        refreshSubscription(newSub.id)
    }

    fun refreshSubscription(id: String) {
        val target = _uiState.value.subscriptions.find { it.id == id } ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingSubs = true) }
            val result = subscriptionRepo.fetchAndParse(target)

            val updatedSubs = _uiState.value.subscriptions.map {
                if (it.id == id) result.updatedSubscription else it
            }

            val updatedServers = if (result.parsedServers.isNotEmpty()) {
                val retained = _uiState.value.servers.filterNot { it.subscriptionId == id }
                retained + result.parsedServers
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
        val currentSubs = _uiState.value.subscriptions
        if (currentSubs.isEmpty() || _uiState.value.isRefreshingSubs) return

        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingSubs = true) }
            var workingSubs = _uiState.value.subscriptions
            var workingServers = _uiState.value.servers

            for (sub in currentSubs) {
                val result = subscriptionRepo.fetchAndParse(sub)
                workingSubs = workingSubs.map {
                    if (it.id == sub.id) result.updatedSubscription else it
                }
                if (result.parsedServers.isNotEmpty()) {
                    workingServers = workingServers.filterNot { it.subscriptionId == sub.id } + result.parsedServers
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
