package com.zeno.vpn.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.zeno.vpn.data.model.AppSettings
import com.zeno.vpn.data.model.ConnectionStatus
import com.zeno.vpn.ui.components.GlassCard
import com.zeno.vpn.ui.components.ScreenHeader
import com.zeno.vpn.ui.theme.*
import com.zeno.vpn.util.RootHotspotManager
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    settings: AppSettings,
    connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    onUpdateSettings: (AppSettings) -> Unit
) {
    var primaryDns by remember(settings.dnsPrimary) { mutableStateOf(settings.dnsPrimary) }
    var secondaryDns by remember(settings.dnsSecondary) { mutableStateOf(settings.dnsSecondary) }
    var rootStatusMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
    ) {
        ScreenHeader(
            title = "Settings",
            subtitle = "Gaming latency, root hotspot & DNS"
        )

        GlassCard(modifier = Modifier.fillMaxWidth(), highlighted = true) {
            Text("PERFORMANCE & ROOT TETHERING", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
            Spacer(modifier = Modifier.height(12.dp))

            SettingToggleRow(
                title = "Gaming Low-Ping Mode (XUDP)",
                subtitle = "Aggregates game UDP packets with 128KB low-jitter buffers and TCP_NODELAY",
                checked = settings.gamingLowPing,
                onCheckedChange = { onUpdateSettings(settings.copy(gamingLowPing = it)) }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 8.dp))
            SettingToggleRow(
                title = "Hotspot VPN Share (Root)",
                subtitle = "Routes Wi-Fi hotspot & USB tethering through tun0 via iptables/ip rule",
                checked = settings.rootHotspotShare,
                onCheckedChange = { enabled ->
                    onUpdateSettings(settings.copy(rootHotspotShare = enabled))
                    scope.launch {
                        if (enabled) {
                            val res = if (connectionStatus == ConnectionStatus.CONNECTED) {
                                RootHotspotManager.enableHotspotVpnShare("tun0")
                            } else {
                                RootHotspotManager.RootResult(
                                    true,
                                    "Enabled. Turn on your phone Hotspot, then connect VPN (su permission will be requested)."
                                )
                            }
                            rootStatusMsg = res.message
                        } else {
                            val res = RootHotspotManager.disableHotspotVpnShare("tun0")
                            rootStatusMsg = res.message
                        }
                    }
                }
            )
            if (!rootStatusMsg.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = rootStatusMsg!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = CyberPurple
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("TUNNEL ROUTING", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
            Spacer(modifier = Modifier.height(12.dp))

            SettingToggleRow(
                title = "Bypass Local Network (LAN)",
                subtitle = "Keep local Wi-Fi devices accessible directly",
                checked = settings.bypassLan,
                onCheckedChange = { onUpdateSettings(settings.copy(bypassLan = it)) }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 8.dp))
            SettingToggleRow(
                title = "Enable IPv6 Tunneling",
                subtitle = "Route IPv6 traffic through VPN interface",
                checked = settings.enableIpv6,
                onCheckedChange = { onUpdateSettings(settings.copy(enableIpv6 = it)) }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 8.dp))
            SettingToggleRow(
                title = "Auto Reconnect",
                subtitle = "Restore tunnel automatically after network switch",
                checked = settings.autoReconnect,
                onCheckedChange = { onUpdateSettings(settings.copy(autoReconnect = it)) }
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("CUSTOM DNS RESOLVERS", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = primaryDns,
                onValueChange = { primaryDns = it },
                label = { Text("Primary DNS") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = secondaryDns,
                onValueChange = { secondaryDns = it },
                label = { Text("Secondary DNS") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = {
                    onUpdateSettings(
                        settings.copy(
                            dnsPrimary = primaryDns.ifBlank { "1.1.1.1" },
                            dnsSecondary = secondaryDns.ifBlank { "8.8.8.8" }
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = NeonCyan),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save DNS Settings", color = SpaceBlack)
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}
