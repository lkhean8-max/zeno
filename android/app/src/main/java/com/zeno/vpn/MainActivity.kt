package com.zeno.vpn

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.zeno.vpn.data.model.ConnectionStatus
import com.zeno.vpn.ui.ZenoViewModel
import com.zeno.vpn.ui.navigation.ZenoMainApp
import com.zeno.vpn.ui.theme.ZenoVpnTheme

class MainActivity : ComponentActivity() {
    private val viewModel: ZenoViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ZenoVpnTheme {
                val state by viewModel.uiState.collectAsState()

                val vpnPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    if (result.resultCode == Activity.RESULT_OK) {
                        viewModel.startVpnConnection()
                    } else {
                        viewModel.setError("VPN permission is required to establish an encrypted tunnel.")
                    }
                }

                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { _ ->
                    val prepareIntent = VpnService.prepare(this@MainActivity)
                    if (prepareIntent != null) {
                        vpnPermissionLauncher.launch(prepareIntent)
                    } else {
                        viewModel.startVpnConnection()
                    }
                }

                fun handleToggleConnect() {
                    if (state.connectionStatus == ConnectionStatus.CONNECTED ||
                        state.connectionStatus == ConnectionStatus.CONNECTING
                    ) {
                        viewModel.stopVpnConnection()
                        return
                    }

                    if (state.selectedServer == null) {
                        viewModel.setError("Select or import a server before connecting.")
                        return
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        return
                    }

                    val prepareIntent = VpnService.prepare(this@MainActivity)
                    if (prepareIntent != null) {
                        vpnPermissionLauncher.launch(prepareIntent)
                    } else {
                        viewModel.startVpnConnection()
                    }
                }

                ZenoMainApp(
                    connectionStatus = state.connectionStatus,
                    servers = state.servers,
                    selectedServer = state.selectedServer,
                    subscriptions = state.subscriptions,
                    durationSeconds = state.durationSeconds,
                    trafficStats = state.trafficStats,
                    settings = state.settings,
                    isRefreshingSubs = state.isRefreshingSubs,
                    isTestingLatency = state.isTestingLatency,
                    errorMessage = state.errorMessage,
                    importFeedback = state.importFeedback,
                    backendBaseUrl = state.backendBaseUrl,
                    remoteSession = state.remoteSession,
                    remoteSubscription = state.remoteSubscription,
                    remoteHistory = state.remoteHistory,
                    remoteNotifications = state.remoteNotifications,
                    unreadNotificationCount = state.unreadNotificationCount,
                    remoteServerCount = state.remoteServerCount,
                    isSyncingAccount = state.isSyncingAccount,
                    accountFeedback = state.accountFeedback,
                    onToggleConnect = ::handleToggleConnect,
                    onDismissError = { viewModel.setError(null) },
                    onSelectServer = viewModel::selectServer,
                    onDeleteServer = viewModel::deleteServer,
                    onTestAllLatency = viewModel::testAllServerLatency,
                    onAddSubscription = viewModel::addSubscription,
                    onRefreshSubscription = viewModel::refreshSubscription,
                    onRefreshAllSubscriptions = viewModel::refreshAllSubscriptions,
                    onDeleteSubscription = viewModel::deleteSubscription,
                    onImportRawText = viewModel::importRawText,
                    onImportFileUri = viewModel::importFileUri,
                    onUpdateSettings = viewModel::updateSettings,
                    onDismissAccountFeedback = { viewModel.setAccountFeedback(null) },
                    onUpdateBackendUrl = viewModel::updateBackendBaseUrl,
                    onRegisterAccount = viewModel::registerRemoteAccount,
                    onRecoverAccount = viewModel::recoverRemoteAccount,
                    onSyncRemoteAccount = { viewModel.syncRemoteAccount(silent = false) },
                    onMarkNotificationRead = viewModel::markRemoteNotificationRead,
                    onMarkAllNotificationsRead = viewModel::markAllRemoteNotificationsRead,
                    onSignOutRemoteAccount = viewModel::signOutRemoteAccount
                )
            }
        }
    }
}
