package com.zeno.vpn.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zeno.vpn.data.model.ServerProfile
import com.zeno.vpn.ui.components.GlassCard
import com.zeno.vpn.ui.components.ProtocolBadge
import com.zeno.vpn.ui.components.QrExportDialog
import com.zeno.vpn.ui.components.ScreenHeader
import com.zeno.vpn.ui.theme.*

@Composable
fun ServersScreen(
    servers: List<ServerProfile>,
    selectedServerId: String?,
    isTestingLatency: Boolean = false,
    onSelectServer: (ServerProfile) -> Unit,
    onDeleteServer: (String) -> Unit,
    onTestAllLatency: () -> Unit = {},
    onNavigateToImport: () -> Unit,
    onRefreshSubscriptions: () -> Unit
) {
    var qrTarget by remember { mutableStateOf<ServerProfile?>(null) }

    if (qrTarget != null) {
        val srv = qrTarget!!
        QrExportDialog(
            title = srv.name,
            subtitle = "${srv.protocol.displayName} • ${srv.address}:${srv.port}",
            payload = srv.rawUri,
            onDismiss = { qrTarget = null }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp)
    ) {
        ScreenHeader(
            title = "Servers",
            subtitle = "${servers.size} configuration(s) stored",
            trailing = {
                Row {
                    IconButton(
                        onClick = onTestAllLatency,
                        enabled = servers.isNotEmpty() && !isTestingLatency
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Speed,
                            contentDescription = "Test TCP Latency",
                            tint = StatusConnected
                        )
                    }
                    IconButton(onClick = onRefreshSubscriptions) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh Subscriptions",
                            tint = NeonCyan
                        )
                    }
                    IconButton(onClick = onNavigateToImport) {
                        Icon(
                            imageVector = Icons.Rounded.AddCircleOutline,
                            contentDescription = "Import Config",
                            tint = CyberPurple
                        )
                    }
                }
            }
        )

        if (servers.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Dns,
                            contentDescription = null,
                            tint = NeonCyan,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "No Servers Configured",
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Import a configuration URI, QR code, file, or subscription URL to populate your server list.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = onNavigateToImport,
                            colors = ButtonDefaults.buttonColors(containerColor = NeonCyan)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, tint = SpaceBlack)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Import Configuration", color = SpaceBlack)
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(servers, key = { it.id }) { server ->
                    val isSelected = server.id == selectedServerId
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        highlighted = isSelected,
                        onClick = { onSelectServer(server) }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (isSelected) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked,
                                contentDescription = "Select",
                                tint = if (isSelected) NeonCyan else TextMuted
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = server.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    ProtocolBadge(protocol = server.protocol.displayName)
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "${server.address}:${server.port} • ${server.network}/${server.security}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (server.latencyMs != null) {
                                val pingColor = when {
                                    server.latencyMs < 150 -> StatusConnected
                                    server.latencyMs < 350 -> StatusConnecting
                                    else -> StatusError
                                }
                                Text(
                                    text = "${server.latencyMs}ms",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = pingColor,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }
                            IconButton(onClick = { qrTarget = server }) {
                                Icon(
                                    imageVector = Icons.Rounded.QrCode2,
                                    contentDescription = "Export QR Code",
                                    tint = NeonCyan
                                )
                            }
                            IconButton(onClick = { onDeleteServer(server.id) }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete Server",
                                    tint = StatusError
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
