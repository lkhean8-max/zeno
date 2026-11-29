package com.zeno.vpn.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.zeno.vpn.ui.components.GlassCard
import com.zeno.vpn.ui.components.ScreenHeader
import com.zeno.vpn.ui.theme.*
import com.zeno.vpn.util.VpnLogStore

@Composable
fun LogsScreen() {
    val logs by VpnLogStore.logs.collectAsState()
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp)
    ) {
        ScreenHeader(
            title = "System Logs",
            subtitle = "${logs.size} event(s) recorded",
            trailing = {
                Row {
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(VpnLogStore.exportText()))
                        },
                        enabled = logs.isNotEmpty()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy Logs",
                            tint = NeonCyan
                        )
                    }
                    IconButton(
                        onClick = { VpnLogStore.clear() },
                        enabled = logs.isNotEmpty()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteSweep,
                            contentDescription = "Clear Logs",
                            tint = StatusError
                        )
                    }
                }
            }
        )

        if (logs.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "No VPN Logs Yet",
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Tap Connect on the Home screen to inspect real-time Xray core, TUN, and root hotspot diagnostics here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }
        } else {
            GlassCard(
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 16.dp
            ) {
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(logs) { entry ->
                        val levelColor = when (entry.level) {
                            "ERROR" -> StatusError
                            "WARN" -> StatusConnecting
                            else -> NeonCyan
                        }
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "[${entry.timestamp}] [${entry.level}] [${entry.tag}]",
                                style = MaterialTheme.typography.labelSmall,
                                color = levelColor
                            )
                            Text(
                                text = entry.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}
