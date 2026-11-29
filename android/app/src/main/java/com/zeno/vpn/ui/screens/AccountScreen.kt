package com.zeno.vpn.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zeno.vpn.data.model.*
import com.zeno.vpn.ui.components.GlassCard
import com.zeno.vpn.ui.components.ScreenHeader
import com.zeno.vpn.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

@Composable
fun AccountScreen(
    backendBaseUrl: String,
    session: RemoteAccountSession?,
    subscription: RemoteSubscriptionStatus,
    history: List<RemoteEntitlementHistoryItem>,
    notifications: List<RemoteNotificationItem>,
    remoteServerCount: Int,
    isSyncing: Boolean,
    feedbackMessage: String?,
    onDismissFeedback: () -> Unit,
    onUpdateBackendUrl: (String) -> Unit,
    onRegisterAccount: (String) -> Unit,
    onRecoverAccount: (String, String) -> Unit,
    onSyncNow: () -> Unit,
    onMarkNotificationRead: (Long) -> Unit,
    onMarkAllNotificationsRead: () -> Unit,
    onSignOut: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var urlInput by remember(backendBaseUrl) { mutableStateOf(backendBaseUrl) }
    var showServerConfig by remember { mutableStateOf(false) }
    var usernameInput by remember { mutableStateOf("") }
    var showRecoveryForm by remember { mutableStateOf(false) }
    var recoverCodeInput by remember { mutableStateOf("") }
    var recoverKeyInput by remember { mutableStateOf("") }
    var showRecoveryKey by remember { mutableStateOf(false) }
    var copiedNotice by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
    ) {
        ScreenHeader(
            title = "ZENO Account",
            subtitle = "Subscription pass & notifications",
            trailing = {
                Row {
                    IconButton(onClick = { showServerConfig = !showServerConfig }) {
                        Icon(
                            imageVector = Icons.Rounded.Dns,
                            contentDescription = "Backend Endpoint",
                            tint = TextSecondary
                        )
                    }
                    if (session != null) {
                        IconButton(onClick = onSyncNow, enabled = !isSyncing) {
                            Icon(
                                imageVector = Icons.Rounded.Sync,
                                contentDescription = "Sync Account",
                                tint = NeonCyan
                            )
                        }
                    }
                }
            }
        )

        if (isSyncing) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                color = NeonCyan,
                trackColor = GlassBorderSubtle
            )
        }

        val bannerText = copiedNotice ?: feedbackMessage
        if (!bannerText.isNullOrBlank()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = bannerText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NeonCyan,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = {
                        copiedNotice = null
                        onDismissFeedback()
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss",
                            tint = TextSecondary
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        if (showServerConfig) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "ZENO BACKEND SERVER URL",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeonCyan
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("API Base URL (e.g. https://zeno.onrender.com)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = {
                        onUpdateBackendUrl(urlInput)
                        showServerConfig = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NeonCyan),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Save Server Endpoint", color = SpaceBlack, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        if (session == null) {
            // NOT REGISTERED YET -> REGISTER OR RECOVER ACCOUNT
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (showRecoveryForm) "RECOVER EXISTING ACCOUNT" else "CREATE ZENO ACCOUNT",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeonCyan
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (showRecoveryForm) {
                        "Enter your ZENO Account ID and Recovery Key to restore your subscription pass on this phone."
                    } else {
                        "Create your free ZENO Account ID. Share your ID with the admin to receive free VPN subscriptions directly inside the app."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(12.dp))

                if (!showRecoveryForm) {
                    OutlinedTextField(
                        value = usernameInput,
                        onValueChange = { usernameInput = it },
                        label = { Text("Preferred Username (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { onRegisterAccount(usernameInput) },
                        enabled = !isSyncing,
                        colors = ButtonDefaults.buttonColors(containerColor = NeonCyan),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Generate My ZENO Account ID", color = SpaceBlack, fontWeight = FontWeight.Bold)
                    }
                } else {
                    OutlinedTextField(
                        value = recoverCodeInput,
                        onValueChange = { recoverCodeInput = it },
                        label = { Text("Account ID (e.g. ZENO-123456)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = recoverKeyInput,
                        onValueChange = { recoverKeyInput = it },
                        label = { Text("Recovery Key") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { onRecoverAccount(recoverCodeInput, recoverKeyInput) },
                        enabled = !isSyncing && recoverCodeInput.isNotBlank() && recoverKeyInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = CyberPurple),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Restore Account Session", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                TextButton(
                    onClick = { showRecoveryForm = !showRecoveryForm },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (showRecoveryForm) "Create a new account instead" else "Already have an Account ID? Recover it",
                        color = TextSecondary
                    )
                }
            }
        } else {
            // SIGNED-IN ACCOUNT IDENTITY CARD
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "YOUR ZENO ACCOUNT ID",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonCyan
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = session.accountCode,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = "User: ${session.username}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                    FilledTonalButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(session.accountCode))
                            copiedNotice = "Copied ${session.accountCode} — send this ID to the admin!"
                        }
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy ID", modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy ID")
                    }
                }

                HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (showRecoveryKey) "Key: ${session.recoveryKey.take(16)}..." else "Recovery Key: ••••••••••••••••",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        if (!showRecoveryKey) {
                            showRecoveryKey = true
                        } else {
                            clipboard.setText(AnnotatedString(session.recoveryKey))
                            copiedNotice = "Recovery Key copied! Keep it private."
                        }
                    }) {
                        Text(if (showRecoveryKey) "Copy Key" else "Reveal Key", color = NeonCyan)
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // SUBSCRIPTION STATUS CARD
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "SUBSCRIPTION STATUS",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan
                    )
                    StatusPill(
                        label = if (subscription.hasActiveSubscription) "ACTIVE" else "INACTIVE",
                        active = subscription.hasActiveSubscription
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))

                if (subscription.hasActiveSubscription) {
                    Text(
                        text = subscription.planName.ifBlank { "ZENO Free Pass" },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    if (subscription.expiresAt != null) {
                        val remainingMs = (subscription.expiresAt - System.currentTimeMillis()).coerceAtLeast(0L)
                        val daysLeft = TimeUnit.MILLISECONDS.toDays(remainingMs)
                        val hoursLeft = TimeUnit.MILLISECONDS.toHours(remainingMs) % 24
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Expires: ${formatTimestamp(subscription.expiresAt)} (${daysLeft}d ${hoursLeft}h left)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NeonCyan
                        )
                    }
                    if (subscription.grantReason.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Note: ${subscription.grantReason}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Assigned VPN Servers: $remoteServerCount active in Servers tab",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                } else {
                    Text(
                        text = "No Active Subscription",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Copy your Account ID (${session.accountCode}) above and send it to the ZENO admin to receive a free pass.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = onSyncNow,
                    enabled = !isSyncing,
                    colors = ButtonDefaults.buttonColors(containerColor = NeonCyan),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = SpaceBlack, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Refresh Subscription & Servers", color = SpaceBlack, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // NOTIFICATION CENTER
            val unreadCount = notifications.count { !it.isRead }
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (unreadCount > 0) "NOTIFICATIONS ($unreadCount NEW)" else "NOTIFICATIONS",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan
                    )
                    if (unreadCount > 0) {
                        TextButton(onClick = onMarkAllNotificationsRead) {
                            Text("Mark all read", color = NeonCyan)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))

                if (notifications.isEmpty()) {
                    Text(
                        text = "No notifications yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                } else {
                    notifications.take(15).forEachIndexed { idx, notif ->
                        if (idx > 0) {
                            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 8.dp))
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { if (!notif.isRead) onMarkNotificationRead(notif.id) }
                                .padding(vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = notif.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (notif.isRead) FontWeight.Medium else FontWeight.Bold,
                                    color = if (notif.isRead) TextPrimary else NeonCyan,
                                    modifier = Modifier.weight(1f)
                                )
                                if (!notif.isRead) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(NeonCyan)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = notif.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                            Text(
                                text = formatTimestamp(notif.createdAt),
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary.copy(alpha = 0.75f)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // SUBSCRIPTION HISTORY
            if (history.isNotEmpty()) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "SUBSCRIPTION HISTORY",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    history.take(10).forEachIndexed { idx, item ->
                        if (idx > 0) {
                            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 8.dp))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.planName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary
                                )
                                Text(
                                    text = "Expires: ${formatTimestamp(item.expiresAt)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                                if (item.revokedReason.isNotBlank()) {
                                    Text(
                                        text = "Revoked: ${item.revokedReason}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFFF7B7B)
                                    )
                                }
                            }
                            StatusPill(
                                label = item.status.uppercase(),
                                active = item.status == "active"
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            OutlinedButton(
                onClick = onSignOut,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Sign Out From This Device", color = TextSecondary)
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun StatusPill(label: String, active: Boolean) {
    val bg = if (active) NeonCyan.copy(alpha = 0.16f) else Color(0xFFFF6B6B).copy(alpha = 0.16f)
    val fg = if (active) NeonCyan else Color(0xFFFF8E8E)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 3.dp)
    ) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = fg, fontWeight = FontWeight.Bold)
    }
}

private fun formatTimestamp(epochMs: Long): String {
    if (epochMs <= 0L) return "—"
    return SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault()).format(Date(epochMs))
}
