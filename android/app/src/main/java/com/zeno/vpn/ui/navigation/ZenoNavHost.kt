package com.zeno.vpn.ui.navigation

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.zeno.vpn.data.model.*
import com.zeno.vpn.ui.components.FuturisticBackground
import com.zeno.vpn.ui.screens.*
import com.zeno.vpn.ui.theme.*

enum class ZenoDestination(val label: String, val icon: ImageVector) {
    DASHBOARD("Home", Icons.Rounded.Shield),
    SERVERS("Server", Icons.Rounded.Dns),
    IMPORT("Import", Icons.Rounded.AddBox),
    OTHER("Other", Icons.Rounded.GridView),
    ACCOUNT("Account", Icons.Rounded.AccountCircle),
    SUBSCRIPTIONS("Subs", Icons.Rounded.CloudSync),
    LOGS("Logs", Icons.Rounded.Terminal),
    SETTINGS("Settings", Icons.Rounded.Tune),
    ABOUT("About", Icons.Rounded.Info)
}

private val BottomNavDestinations = listOf(
    ZenoDestination.DASHBOARD,
    ZenoDestination.SERVERS,
    ZenoDestination.IMPORT,
    ZenoDestination.OTHER
)

@Composable
fun ZenoMainApp(
    connectionStatus: ConnectionStatus,
    servers: List<ServerProfile>,
    selectedServer: ServerProfile?,
    subscriptions: List<SubscriptionItem>,
    durationSeconds: Long,
    trafficStats: VpnTrafficStats,
    settings: AppSettings,
    isRefreshingSubs: Boolean,
    isTestingLatency: Boolean,
    errorMessage: String?,
    importFeedback: String?,
    backendBaseUrl: String,
    remoteSession: RemoteAccountSession?,
    remoteSubscription: RemoteSubscriptionStatus,
    remoteHistory: List<RemoteEntitlementHistoryItem>,
    remoteNotifications: List<RemoteNotificationItem>,
    unreadNotificationCount: Int,
    remoteServerCount: Int,
    isSyncingAccount: Boolean,
    accountFeedback: String?,
    onToggleConnect: () -> Unit,
    onDismissError: () -> Unit,
    onSelectServer: (ServerProfile) -> Unit,
    onDeleteServer: (String) -> Unit,
    onTestAllLatency: () -> Unit,
    onAddSubscription: (String, String) -> Unit,
    onRefreshSubscription: (String) -> Unit,
    onRefreshAllSubscriptions: () -> Unit,
    onDeleteSubscription: (String) -> Unit,
    onImportRawText: (String) -> Unit,
    onImportFileUri: (Uri) -> Unit,
    onUpdateSettings: (AppSettings) -> Unit,
    onDismissAccountFeedback: () -> Unit,
    onUpdateBackendUrl: (String) -> Unit,
    onRegisterAccount: (String) -> Unit,
    onRecoverAccount: (String, String) -> Unit,
    onSyncRemoteAccount: () -> Unit,
    onMarkNotificationRead: (Long) -> Unit,
    onMarkAllNotificationsRead: () -> Unit,
    onSignOutRemoteAccount: () -> Unit
) {
    var currentTab by remember { mutableStateOf(ZenoDestination.DASHBOARD) }
    val isOtherSubScreen = currentTab !in BottomNavDestinations

    BackHandler(enabled = isOtherSubScreen) {
        currentTab = ZenoDestination.OTHER
    }

    FuturisticBackground {
        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                NavigationBar(
                    containerColor = DeepNavy.copy(alpha = 0.92f),
                    contentColor = NeonCyan
                ) {
                    BottomNavDestinations.forEach { dest ->
                        val selected = if (dest == ZenoDestination.OTHER) {
                            currentTab == ZenoDestination.OTHER || isOtherSubScreen
                        } else {
                            currentTab == dest
                        }
                        NavigationBarItem(
                            selected = selected,
                            onClick = { currentTab = dest },
                            icon = {
                                if (dest == ZenoDestination.OTHER && unreadNotificationCount > 0) {
                                    BadgedBox(
                                        badge = {
                                            Badge {
                                                Text(unreadNotificationCount.coerceAtMost(99).toString())
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = dest.icon,
                                            contentDescription = dest.label
                                        )
                                    }
                                } else {
                                    Icon(
                                        imageVector = dest.icon,
                                        contentDescription = dest.label
                                    )
                                }
                            },
                            label = {
                                Text(
                                    text = dest.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = SpaceBlack,
                                selectedTextColor = NeonCyan,
                                indicatorColor = NeonCyan,
                                unselectedIconColor = TextSecondary,
                                unselectedTextColor = TextSecondary
                            )
                        )
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isOtherSubScreen) {
                    TextButton(
                        onClick = { currentTab = ZenoDestination.OTHER },
                        modifier = Modifier.padding(start = 12.dp, top = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowBack,
                            contentDescription = "Back to Other",
                            tint = NeonCyan
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Back to Other",
                            color = NeonCyan,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (currentTab) {
                        ZenoDestination.DASHBOARD -> DashboardScreen(
                            connectionStatus = connectionStatus,
                            selectedServer = selectedServer,
                            durationSeconds = durationSeconds,
                            trafficStats = trafficStats,
                            errorMessage = errorMessage,
                            onToggleConnect = onToggleConnect,
                            onOpenServerSelector = { currentTab = ZenoDestination.SERVERS },
                            onOpenLogs = { currentTab = ZenoDestination.LOGS },
                            onDismissError = onDismissError
                        )
                        ZenoDestination.SERVERS -> ServersScreen(
                            servers = servers,
                            selectedServerId = selectedServer?.id,
                            isTestingLatency = isTestingLatency,
                            onSelectServer = {
                                onSelectServer(it)
                                currentTab = ZenoDestination.DASHBOARD
                            },
                            onDeleteServer = onDeleteServer,
                            onTestAllLatency = onTestAllLatency,
                            onNavigateToImport = { currentTab = ZenoDestination.IMPORT },
                            onRefreshSubscriptions = {
                                onRefreshAllSubscriptions()
                                onSyncRemoteAccount()
                            }
                        )
                        ZenoDestination.IMPORT -> ImportScreen(
                            importFeedback = importFeedback,
                            onImportRawText = onImportRawText,
                            onImportFileUri = onImportFileUri
                        )
                        ZenoDestination.OTHER -> OtherScreen(
                            unreadNotificationCount = unreadNotificationCount,
                            subscriptionCount = subscriptions.size,
                            onNavigate = { currentTab = it }
                        )
                        ZenoDestination.ACCOUNT -> AccountScreen(
                            backendBaseUrl = backendBaseUrl,
                            session = remoteSession,
                            subscription = remoteSubscription,
                            history = remoteHistory,
                            notifications = remoteNotifications,
                            remoteServerCount = remoteServerCount,
                            isSyncing = isSyncingAccount,
                            feedbackMessage = accountFeedback,
                            onDismissFeedback = onDismissAccountFeedback,
                            onUpdateBackendUrl = onUpdateBackendUrl,
                            onRegisterAccount = onRegisterAccount,
                            onRecoverAccount = onRecoverAccount,
                            onSyncNow = onSyncRemoteAccount,
                            onMarkNotificationRead = onMarkNotificationRead,
                            onMarkAllNotificationsRead = onMarkAllNotificationsRead,
                            onSignOut = onSignOutRemoteAccount
                        )
                        ZenoDestination.SUBSCRIPTIONS -> SubscriptionsScreen(
                            subscriptions = subscriptions,
                            isRefreshing = isRefreshingSubs,
                            onAddSubscription = onAddSubscription,
                            onRefreshSubscription = onRefreshSubscription,
                            onRefreshAll = onRefreshAllSubscriptions,
                            onDeleteSubscription = onDeleteSubscription
                        )
                        ZenoDestination.LOGS -> LogsScreen()
                        ZenoDestination.SETTINGS -> SettingsScreen(
                            settings = settings,
                            connectionStatus = connectionStatus,
                            onUpdateSettings = onUpdateSettings
                        )
                        ZenoDestination.ABOUT -> AboutScreen()
                    }
                }
            }
        }
    }
}
