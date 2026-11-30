package com.zeno.vpn.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zeno.vpn.data.model.ConnectionStatus
import com.zeno.vpn.data.model.ServerProfile
import com.zeno.vpn.data.model.VpnTrafficStats
import com.zeno.vpn.ui.components.*
import com.zeno.vpn.ui.theme.*
import com.zeno.vpn.util.FormatUtils

@Composable
fun DashboardScreen(
    connectionStatus: ConnectionStatus,
    selectedServer: ServerProfile?,
    durationSeconds: Long,
    trafficStats: VpnTrafficStats,
    errorMessage: String?,
    onToggleConnect: () -> Unit,
    onOpenServerSelector: () -> Unit,
    onOpenLogs: () -> Unit,
    onDismissError: () -> Unit
) {
    val context = LocalContext.current
    var showQrForServer by remember { mutableStateOf<ServerProfile?>(null) }

    if (showQrForServer != null && !showQrForServer!!.isLocked) {
        val srv = showQrForServer!!
        QrExportDialog(
            title = srv.name,
            subtitle = "${srv.protocol.displayName} • ${srv.address}:${srv.port}",
            payload = srv.rawUri,
            onDismiss = { showQrForServer = null }
        )
    }

    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (connectionStatus == ConnectionStatus.CONNECTING || connectionStatus == ConnectionStatus.CONNECTED) 1.07f else 1.02f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )

    val statusColor = when (connectionStatus) {
        ConnectionStatus.CONNECTED -> StatusConnected
        ConnectionStatus.CONNECTING, ConnectionStatus.DISCONNECTING -> StatusConnecting
        ConnectionStatus.ERROR -> StatusError
        ConnectionStatus.DISCONNECTED -> NeonCyan
    }

    val statusLabel = when (connectionStatus) {
        ConnectionStatus.DISCONNECTED -> "DISCONNECTED"
        ConnectionStatus.CONNECTING -> "CONNECTING..."
        ConnectionStatus.CONNECTED -> "PROTECTED"
        ConnectionStatus.DISCONNECTING -> "DISCONNECTING..."
        ConnectionStatus.ERROR -> "CONNECTION ERROR"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ScreenHeader(
            title = "ZENO VPN",
            subtitle = "Encrypted Tunnel Client",
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onOpenLogs) {
                        Icon(
                            imageVector = Icons.Rounded.Terminal,
                            contentDescription = "System Logs",
                            tint = NeonCyan
                        )
                    }
                    ProtocolBadge(protocol = selectedServer?.protocol?.displayName ?: "NO NODE")
                }
            }
        )

        if (!errorMessage.isNullOrBlank()) {
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                highlighted = true
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = "Error",
                        tint = StatusError
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismissError) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss",
                            tint = TextSecondary
                        )
                    }
                }
            }
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(196.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(182.dp)
                    .scale(pulseScale)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                statusColor.copy(alpha = 0.25f),
                                Color.Transparent
                            )
                        )
                    )
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(148.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF141E3C),
                                Color(0xFF1D1542)
                            )
                        )
                    )
                    .border(
                        width = 2.5.dp,
                        brush = Brush.linearGradient(listOf(statusColor, CyberPurple)),
                        shape = CircleShape
                    )
                    .clickable(onClick = onToggleConnect)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Rounded.PowerSettingsNew,
                        contentDescription = "Connect or Disconnect",
                        tint = statusColor,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (connectionStatus == ConnectionStatus.CONNECTED) "TAP TO STOP" else "TAP TO CONNECT",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = statusLabel,
            style = MaterialTheme.typography.titleMedium,
            color = statusColor,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = FormatUtils.formatDuration(durationSeconds),
            style = MaterialTheme.typography.headlineLarge,
            color = TextPrimary
        )

        Spacer(modifier = Modifier.height(14.dp))

        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            highlighted = selectedServer != null,
            onClick = onOpenServerSelector
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Public,
                    contentDescription = "Selected Server",
                    tint = NeonCyan,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SELECTED SERVER",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = selectedServer?.name ?: "No server selected",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (selectedServer != null) {
                            "${selectedServer.address}:${selectedServer.port} • ${selectedServer.network.uppercase()}"
                        } else {
                            "Tap to choose or import a server configuration"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (selectedServer != null) {
                    IconButton(onClick = { showQrForServer = selectedServer }) {
                        Icon(
                            imageVector = Icons.Rounded.QrCode2,
                            contentDescription = "Export QR Code",
                            tint = CyberPurple
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "Change Server",
                    tint = NeonCyan
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GlassCard(modifier = Modifier.weight(1f), cornerRadius = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ArrowDownward, contentDescription = "Download", tint = NeonCyan, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("DOWNLOAD", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${FormatUtils.formatBytes(trafficStats.downloadSpeedBytesPerSec)}/s",
                    style = MaterialTheme.typography.titleLarge,
                    color = NeonCyan
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Total: ${FormatUtils.formatBytes(trafficStats.downloadBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )
            }

            GlassCard(modifier = Modifier.weight(1f), cornerRadius = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "Upload", tint = CyberPurple, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("UPLOAD", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${FormatUtils.formatBytes(trafficStats.uploadSpeedBytesPerSec)}/s",
                    style = MaterialTheme.typography.titleLarge,
                    color = CyberPurple
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Total: ${FormatUtils.formatBytes(trafficStats.uploadBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Direct Contact Admin (@Fuji_Zeno) & System Logs Action Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/Fuji_Zeno"))
                    context.startActivity(intent)
                },
                modifier = Modifier.weight(1.3f)
            ) {
                Icon(Icons.Rounded.Send, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Admin @Fuji_Zeno", color = NeonCyan, maxLines = 1)
            }

            OutlinedButton(
                onClick = onOpenLogs,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.Terminal, contentDescription = null, tint = CyberPurple, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("System Logs", color = TextPrimary, maxLines = 1)
            }
        }
    }
}
