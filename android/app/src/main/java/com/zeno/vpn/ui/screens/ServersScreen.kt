package com.zeno.vpn.ui.screens

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zeno.vpn.data.model.ServerProfile
import com.zeno.vpn.ui.components.GlassCard
import com.zeno.vpn.ui.components.QrExportDialog
import com.zeno.vpn.ui.components.ScreenHeader
import com.zeno.vpn.ui.theme.*

@Composable
fun ServersScreen(
    servers: List<ServerProfile>,
    selectedServerId: String?,
    isTestingLatency: Boolean,
    onSelectServer: (ServerProfile) -> Unit,
    onToggleServerLock: (String) -> Unit,
    onDeleteServer: (String) -> Unit,
    onTestAllLatency: () -> Unit,
    onNavigateToImport: () -> Unit,
    onRefreshSubscriptions: () -> Unit
) {
    val context = LocalContext.current
    var qrServer by remember { mutableStateOf<ServerProfile?>(null) }

    if (qrServer != null && !qrServer!!.isLocked) {
        val srv = qrServer!!
        QrExportDialog(
            title = srv.name,
            subtitle = "${srv.protocol.displayName} • ${srv.address}:${srv.port}",
            payload = srv.rawUri,
            onDismiss = { qrServer = null }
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
                items(servers, key = { it.id }) { srv ->
                    val isSelected = srv.id == selectedServerId
                    GlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectServer(srv) },
                        highlighted = isSelected
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = srv.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (isSelected) NeonCyan else TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (srv.isLocked) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Icon(
                                            imageVector = Icons.Rounded.Lock,
                                            contentDescription = "Locked",
                                            tint = CyberPurple,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = if (srv.isLocked) {
                                        "${srv.protocol.displayName} • Locked Config"
                                    } else {
                                        "${srv.protocol.displayName} • ${srv.address}:${srv.port}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                                if (srv.latencyMs != null) {
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = if (srv.latencyMs >= 0) "${srv.latencyMs} ms" else "Timeout",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (srv.latencyMs in 1..250) StatusConnected else StatusError
                                    )
                                }
                            }

                            if (srv.isLocked) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = "Locked",
                                    tint = CyberPurple,
                                    modifier = Modifier.padding(horizontal = 10.dp)
                                )
                            } else {
                                IconButton(onClick = { onToggleServerLock(srv.id) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.LockOpen,
                                        contentDescription = "Lock Config",
                                        tint = TextSecondary
                                    )
                                }
                            }

                            if (!srv.isLocked) {
                                IconButton(onClick = { qrServer = srv }) {
                                    Icon(Icons.Rounded.QrCode2, contentDescription = "QR", tint = CyberPurple)
                                }
                                IconButton(onClick = {
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, srv.rawUri)
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, "Share Config"))
                                }) {
                                    Icon(Icons.Rounded.Share, contentDescription = "Share", tint = NeonCyan)
                                }
                            }

                            IconButton(onClick = { onDeleteServer(srv.id) }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = StatusError)
                            }
                        }
                    }
                }
            }
        }
    }
}
