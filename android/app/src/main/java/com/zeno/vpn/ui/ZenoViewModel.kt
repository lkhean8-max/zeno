package com.zeno.vpn.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zeno.vpn.data.local.ZenoStorage
import com.zeno.vpn.data.model.*
import com.zeno.vpn.data.repository.RemoteAccountRepository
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
    val importFeedback: String? = null,
    val backendBaseUrl: String = ZenoStorage.DEFAULT_BACKEND_URL,
    val remoteSession: RemoteAccountSession? = null,
    val remoteSubscription: RemoteSubscriptionStatus = RemoteSubscriptionStatus(),
    val remoteHistory: List<RemoteEntitlementHistoryItem> = emptyList(),
    val remoteNotifications: List<RemoteNotificationItem> = emptyList(),
    val isSyncingAccount: Boolean = false,
    val accountFeedback: String? = null
) {
    val selectedServer: ServerProfile?
        get() = servers.find { it.id == selectedServerId }

    val unreadNotificationCount: Int
        get() = remoteNotifications.count { !it.isRead }

    val remoteServerCount: Int
        get() = servers.count { it.subscriptionId == ZenoStorage.REMOTE_SUBSCRIPTION_TAG }
}

class ZenoViewModel(application: Application) : AndroidViewModel(application) {
    private val storage = ZenoStorage(application.applicationContext)
    private val subscriptionRepo = SubscriptionRepository()
    private val remoteAccountRepo = RemoteAccountRepository()

    private val _uiState = MutableStateFlow(
        ZenoUiState(
            servers = storage.getServers(),
            selectedServerId = storage.getSelectedServerId(),
            subscriptions = storage.getSubscriptions(),
            settings = storage.getSettings(),
            backendBaseUrl = storage.getBackendBaseUrl(),
            remoteSession = storage.getRemoteSession(),
            remoteSubscription = storage.getRemoteSubscription(),
            remoteHistory = storage.getRemoteHistory(),
            remoteNotifications = storage.getRemoteNotifications()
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
        if (storage.getRemoteSession() != null) {
            syncRemoteAccount(silent = true)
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
                    val ping = LatencyTester.measureTcpLatencyMs(profile.address, profile.port)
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

    fun setAccountFeedback(message: String?) {
        _uiState.update { it.copy(accountFeedback = message) }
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
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return
        val newItem = SubscriptionItem(
            name = name.trim().ifBlank { "Subscription ${_uiState.value.subscriptions.size + 1}" },
            url = cleanUrl
        )
        val updated = _uiState.value.subscriptions + newItem
        storage.saveSubscriptions(updated)
        _uiState.update { it.copy(subscriptions = updated) }
        refreshSubscription(newItem.id)
    }

    fun refreshSubscription(subId: String) {
        val target = _uiState.value.subscriptions.find { it.id == subId } ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingSubs = true) }
            val result = subscriptionRepo.fetchAndParse(target)
            val updatedSubs = _uiState.value.subscriptions.map {
                if (it.id == subId) result.updatedSubscription else it
            }
            val updatedServers = if (result.parsedServers.isNotEmpty()) {
                _uiState.value.servers.filterNot { it.subscriptionId == subId } + result.parsedServers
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

    // =========================================================================
    // REMOTE ACCOUNT, SUBSCRIPTION ENTITLEMENTS, CONFIG DISTRIBUTION & NOTIFS
    // =========================================================================

    fun updateBackendBaseUrl(newUrl: String) {
        val cleaned = newUrl.trim().trimEnd('/').ifBlank { ZenoStorage.DEFAULT_BACKEND_URL }
        storage.saveBackendBaseUrl(cleaned)
        _uiState.update {
            it.copy(
                backendBaseUrl = cleaned,
                accountFeedback = "Server endpoint updated to $cleaned"
            )
        }
    }

    fun registerRemoteAccount(desiredUsername: String) {
        if (_uiState.value.isSyncingAccount) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncingAccount = true, accountFeedback = null) }
            val result = remoteAccountRepo.registerAccount(_uiState.value.backendBaseUrl, desiredUsername)
            result.fold(
                onSuccess = { session ->
                    storage.saveRemoteSession(session)
                    _uiState.update {
                        it.copy(
                            remoteSession = session,
                            isSyncingAccount = false,
                            accountFeedback = "Account created! Your ID is ${session.accountCode}"
                        )
                    }
                    syncRemoteAccount(silent = true)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSyncingAccount = false,
                            accountFeedback = "Registration error: ${err.message ?: "Unable to reach server"}"
                        )
                    }
                }
            )
        }
    }

    fun recoverRemoteAccount(accountCode: String, recoveryKey: String) {
        if (_uiState.value.isSyncingAccount) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncingAccount = true, accountFeedback = null) }
            val result = remoteAccountRepo.recoverAccount(
                _uiState.value.backendBaseUrl,
                accountCode,
                recoveryKey
            )
            result.fold(
                onSuccess = { session ->
                    storage.saveRemoteSession(session)
                    _uiState.update {
                        it.copy(
                            remoteSession = session,
                            isSyncingAccount = false,
                            accountFeedback = "Account ${session.accountCode} recovered!"
                        )
                    }
                    syncRemoteAccount(silent = true)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSyncingAccount = false,
                            accountFeedback = "Recovery failed: ${err.message ?: "Check Account ID & Recovery Key"}"
                        )
                    }
                }
            )
        }
    }

    fun syncRemoteAccount(silent: Boolean = false) {
        val session = _uiState.value.remoteSession ?: return
        if (_uiState.value.isSyncingAccount) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSyncingAccount = true,
                    accountFeedback = if (silent) it.accountFeedback else null
                )
            }

            val result = remoteAccountRepo.syncFullAccount(_uiState.value.backendBaseUrl, session)
            result.fold(
                onSuccess = { bundle ->
                    // Parse server-distributed configs if entitlement is active; otherwise purge remote servers
                    val parsedRemoteProfiles = if (bundle.subscription.hasActiveSubscription && bundle.configs.isNotEmpty()) {
                        bundle.configs.flatMap { cfg ->
                            val parsed = ConfigParser.parseBatch(cfg.uri).profiles
                            parsed.map { profile ->
                                profile.copy(
                                    name = cfg.name.ifBlank { profile.name },
                                    subscriptionId = ZenoStorage.REMOTE_SUBSCRIPTION_TAG
                                )
                            }
                        }
                    } else {
                        emptyList()
                    }

                    val localOnlyServers = _uiState.value.servers.filterNot {
                        it.subscriptionId == ZenoStorage.REMOTE_SUBSCRIPTION_TAG
                    }
                    val mergedServers = localOnlyServers + parsedRemoteProfiles
                    val nextSelectedId = if (mergedServers.any { it.id == _uiState.value.selectedServerId }) {
                        _uiState.value.selectedServerId
                    } else {
                        mergedServers.firstOrNull()?.id
                    }

                    storage.saveRemoteSession(bundle.session)
                    storage.saveRemoteSubscription(bundle.subscription)
                    storage.saveRemoteHistory(bundle.history)
                    storage.saveRemoteNotifications(bundle.notifications)
                    storage.saveServers(mergedServers)
                    storage.saveSelectedServerId(nextSelectedId)

                    val feedbackMsg = if (silent) {
                        _uiState.value.accountFeedback
                    } else if (bundle.subscription.hasActiveSubscription) {
                        "Synced ${bundle.subscription.planName} (${parsedRemoteProfiles.size} server(s) active)"
                    } else {
                        "Synced account — no active subscription yet"
                    }

                    _uiState.update {
                        it.copy(
                            remoteSession = bundle.session,
                            remoteSubscription = bundle.subscription,
                            remoteHistory = bundle.history,
                            remoteNotifications = bundle.notifications,
                            servers = mergedServers,
                            selectedServerId = nextSelectedId,
                            isSyncingAccount = false,
                            accountFeedback = feedbackMsg
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSyncingAccount = false,
                            accountFeedback = if (silent) it.accountFeedback else "Sync failed: ${err.message}"
                        )
                    }
                }
            )
        }
    }

    fun markRemoteNotificationRead(notificationId: Long) {
        val session = _uiState.value.remoteSession ?: return
        val updated = _uiState.value.remoteNotifications.map {
            if (it.id == notificationId) it.copy(isRead = true) else it
        }
        storage.saveRemoteNotifications(updated)
        _uiState.update { it.copy(remoteNotifications = updated) }
        viewModelScope.launch {
            remoteAccountRepo.markNotificationRead(_uiState.value.backendBaseUrl, session.clientToken, notificationId)
        }
    }

    fun markAllRemoteNotificationsRead() {
        val session = _uiState.value.remoteSession ?: return
        val updated = _uiState.value.remoteNotifications.map { it.copy(isRead = true) }
        storage.saveRemoteNotifications(updated)
        _uiState.update { it.copy(remoteNotifications = updated) }
        viewModelScope.launch {
            remoteAccountRepo.markAllNotificationsRead(_uiState.value.backendBaseUrl, session.clientToken)
        }
    }

    fun signOutRemoteAccount() {
        val localOnlyServers = _uiState.value.servers.filterNot {
            it.subscriptionId == ZenoStorage.REMOTE_SUBSCRIPTION_TAG
        }
        val nextSelectedId = if (localOnlyServers.any { it.id == _uiState.value.selectedServerId }) {
            _uiState.value.selectedServerId
        } else {
            localOnlyServers.firstOrNull()?.id
        }
        storage.saveRemoteSession(null)
        storage.saveRemoteSubscription(RemoteSubscriptionStatus())
        storage.saveRemoteHistory(emptyList())
        storage.saveRemoteNotifications(emptyList())
        storage.saveServers(localOnlyServers)
        storage.saveSelectedServerId(nextSelectedId)

        _uiState.update {
            it.copy(
                remoteSession = null,
                remoteSubscription = RemoteSubscriptionStatus(),
                remoteHistory = emptyList(),
                remoteNotifications = emptyList(),
                servers = localOnlyServers,
                selectedServerId = nextSelectedId,
                accountFeedback = "Signed out of remote account on this device."
            )
        }
    }
}
