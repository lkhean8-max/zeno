package com.zeno.vpn.ui.navigation

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.zeno.vpn.data.model.*
import com.zeno.vpn.ui.components.FuturisticBackground
import com.zeno.vpn.ui.screens.*
import com.zeno.vpn.ui.theme.*

enum class ZenoDestination(val label: String, val icon: ImageVector) {
    DASHBOARD("Home", Icons.Rounded.Shield),
    SERVERS("Servers", Icons.Rounded.Dns),
    SUBSCRIPTIONS("Subs", Icons.Rounded.CloudSync),
    IMPORT("Import", Icons.Rounded.AddBox),
    LOGS("Logs", Icons.Rounded.Terminal),
    SETTINGS("Settings", Icons.Rounded.Tune),
    ABOUT("About", Icons.Rounded.Info)
}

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
    onUpdateSettings: (AppSettings) -> Unit
) {
    var currentTab by remember { mutableStateOf(ZenoDestination.DASHBOARD) }

    FuturisticBackground {
        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                NavigationBar(
                    containerColor = DeepNavy.copy(alpha = 0.92f),
                    contentColor = NeonCyan
                ) {
                    ZenoDestination.entries.forEach { dest ->
                        val selected = currentTab == dest
                        NavigationBarItem(
                            selected = selected,
                            onClick = { currentTab = dest },
                            icon = {
                                Icon(
                                    imageVector = dest.icon,
                                    contentDescription = dest.label
                                )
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
            Box(modifier = Modifier.padding(innerPadding)) {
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
                        onRefreshSubscriptions = onRefreshAllSubscriptions
                    )
                    ZenoDestination.SUBSCRIPTIONS -> SubscriptionsScreen(
                        subscriptions = subscriptions,
                        isRefreshing = isRefreshingSubs,
                        onAddSubscription = onAddSubscription,
                        onRefreshSubscription = onRefreshSubscription,
                        onRefreshAll = onRefreshAllSubscriptions,
                        onDeleteSubscription = onDeleteSubscription
                    )
                    ZenoDestination.IMPORT -> ImportScreen(
                        importFeedback = importFeedback,
                        onImportRawText = onImportRawText,
                        onImportFileUri = onImportFileUri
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
