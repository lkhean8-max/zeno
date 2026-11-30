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
import androidx.compose.ui.unit.dp
import com.zeno.vpn.data.model.SubscriptionItem
import com.zeno.vpn.ui.components.GlassCard
import com.zeno.vpn.ui.components.QrExportDialog
import com.zeno.vpn.ui.components.ScreenHeader
import com.zeno.vpn.ui.theme.*
import com.zeno.vpn.util.FormatUtils

@Composable
fun SubscriptionsScreen(
    subscriptions: List<SubscriptionItem>,
    isRefreshing: Boolean,
    onAddSubscription: (String, String, Boolean) -> Unit,
    onToggleSubscriptionLock: (String) -> Unit,
    onRefreshSubscription: (String) -> Unit,
    onRefreshAll: () -> Unit,
    onDeleteSubscription: (String) -> Unit
) {
    var nameInput by remember { mutableStateOf("") }
    var urlInput by remember { mutableStateOf("") }
    var lockNewSub by remember { mutableStateOf(false) }
    var qrExportSub by remember { mutableStateOf<SubscriptionItem?>(null) }

    if (qrExportSub != null && !qrExportSub!!.isLocked) {
        val sub = qrExportSub!!
        QrExportDialog(
            title = sub.name,
            subtitle = "Subscription URL (${sub.serverCount} nodes)",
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
            subtitle = "Manage & lock remote node lists",
            trailing = {
                IconButton(onClick = onRefreshAll, enabled = !isRefreshing && subscriptions.isNotEmpty()) {
                    Icon(Icons.Rounded.Sync, contentDescription = "Refresh All", tint = NeonCyan)
                }
            }
        )

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("ADD SUBSCRIPTION SOURCE", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = nameInput,
                onValueChange = { nameInput = it },
                label = { Text("Label (e.g., ZENO VIP)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                label = { Text("Subscription URL (https://...)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (lockNewSub) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                    contentDescription = null,
                    tint = if (lockNewSub) CyberPurple else TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Lock Subscription", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text(
                        "Hide URL & block QR/sharing for all imported nodes",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                Switch(
                    checked = lockNewSub,
                    onCheckedChange = { lockNewSub = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = SpaceBlack, checkedTrackColor = NeonCyan)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = {
                    if (urlInput.isNotBlank()) {
                        onAddSubscription(nameInput, urlInput, lockNewSub)
                        nameInput = ""
                        urlInput = ""
                    }
                },
                enabled = urlInput.isNotBlank() && !isRefreshing,
                colors = ButtonDefaults.buttonColors(containerColor = NeonCyan),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = SpaceBlack)
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isRefreshing) "Fetching..." else "Save & Fetch", color = SpaceBlack)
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
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = sub.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary
                                )
                                if (sub.isLocked) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = "Locked",
                                        tint = CyberPurple,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Text(
                                text = if (sub.isLocked) "•••••••••••••••••••• (Locked)" else sub.url,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextMuted,
                                maxLines = 1
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "${sub.serverCount} nodes • Updated ${FormatUtils.formatTimestamp(sub.lastUpdatedAt)}",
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
                        if (sub.isLocked) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "Locked",
                                tint = CyberPurple,
                                modifier = Modifier.padding(horizontal = 10.dp)
                            )
                        } else {
                            IconButton(onClick = { onToggleSubscriptionLock(sub.id) }) {
                                Icon(
                                    imageVector = Icons.Rounded.LockOpen,
                                    contentDescription = "Lock Subscription",
                                    tint = TextSecondary
                                )
                            }
                        }
                        if (!sub.isLocked) {
                            IconButton(onClick = { qrExportSub = sub }) {
                                Icon(Icons.Rounded.QrCode2, contentDescription = "Share QR", tint = CyberPurple)
                            }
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
