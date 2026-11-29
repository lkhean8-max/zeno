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
import com.zeno.vpn.data.model.SubscriptionItem
import com.zeno.vpn.ui.components.GlassCard
import com.zeno.vpn.ui.components.QrExportDialog
import com.zeno.vpn.ui.components.QrScannerDialog
import com.zeno.vpn.ui.components.ScreenHeader
import com.zeno.vpn.ui.theme.*
import com.zeno.vpn.util.FormatUtils

@Composable
fun SubscriptionsScreen(
    subscriptions: List<SubscriptionItem>,
    isRefreshing: Boolean,
    onAddSubscription: (name: String, url: String) -> Unit,
    onRefreshSubscription: (String) -> Unit,
    onRefreshAll: () -> Unit,
    onDeleteSubscription: (String) -> Unit
) {
    var nameInput by remember { mutableStateOf("") }
    var urlInput by remember { mutableStateOf("") }
    var showScanner by remember { mutableStateOf(false) }
    var qrExportSub by remember { mutableStateOf<SubscriptionItem?>(null) }

    if (showScanner) {
        QrScannerDialog(
            onScanned = { scanned ->
                showScanner = false
                if (scanned.startsWith("https://", ignoreCase = true)) {
                    onAddSubscription(
                        nameInput.ifBlank { "Subscription ${subscriptions.size + 1}" },
                        scanned
                    )
                    nameInput = ""
                    urlInput = ""
                } else {
                    urlInput = scanned
                }
            },
            onDismiss = { showScanner = false }
        )
    }

    if (qrExportSub != null) {
        val sub = qrExportSub!!
        QrExportDialog(
            title = sub.name,
            subtitle = "Subscription Feed URL",
            payload = sub.url,
            onDismiss = { qrExportSub = null }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp)
    ) {
        ScreenHeader(
            title = "Subscriptions",
            subtitle = "Manage remote node feeds",
            trailing = {
                Row {
                    IconButton(onClick = { showScanner = true }) {
                        Icon(
                            imageVector = Icons.Rounded.QrCodeScanner,
                            contentDescription = "Scan Subscription QR",
                            tint = CyberPurple
                        )
                    }
                    IconButton(onClick = onRefreshAll, enabled = !isRefreshing && subscriptions.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Rounded.Sync,
                            contentDescription = "Sync All",
                            tint = NeonCyan
                        )
                    }
                }
            }
        )

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "ADD SUBSCRIPTION URL",
                style = MaterialTheme.typography.labelSmall,
                color = NeonCyan
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = nameInput,
                onValueChange = { nameInput = it },
                label = { Text("Subscription Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                label = { Text("HTTPS Subscription URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { showScanner = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, tint = NeonCyan)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Scan QR", color = NeonCyan)
                }
                Button(
                    onClick = {
                        if (urlInput.isNotBlank()) {
                            onAddSubscription(
                                nameInput.ifBlank { "Subscription ${subscriptions.size + 1}" },
                                urlInput.trim()
                            )
                            nameInput = ""
                            urlInput = ""
                        }
                    },
                    enabled = urlInput.isNotBlank() && !isRefreshing,
                    colors = ButtonDefaults.buttonColors(containerColor = NeonCyan),
                    modifier = Modifier.weight(1.4f)
                ) {
                    Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = SpaceBlack)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isRefreshing) "Fetching..." else "Save & Fetch",
                        color = SpaceBlack
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            items(subscriptions, key = { it.id }) { sub ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = sub.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary
                            )
                            Text(
                                text = sub.url,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "${sub.serverCount} nodes • Updated: ${FormatUtils.formatTimestamp(sub.lastUpdatedAt)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonCyan
                            )
                            if (!sub.lastError.isNullOrBlank()) {
                                Text(
                                    text = sub.lastError,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = StatusError
                                )
                            }
                        }
                        IconButton(onClick = { qrExportSub = sub }) {
                            Icon(Icons.Rounded.QrCode2, contentDescription = "Share QR", tint = CyberPurple)
                        }
                        IconButton(onClick = { onRefreshSubscription(sub.id) }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = NeonCyan)
                        }
                        IconButton(onClick = { onDeleteSubscription(sub.id) }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = StatusError)
                        }
                    }
                }
            }
        }
    }
}
