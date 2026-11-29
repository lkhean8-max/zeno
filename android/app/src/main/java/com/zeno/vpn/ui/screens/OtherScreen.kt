package com.zeno.vpn.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zeno.vpn.ui.components.GlassCard
import com.zeno.vpn.ui.components.ScreenHeader
import com.zeno.vpn.ui.navigation.ZenoDestination
import com.zeno.vpn.ui.theme.*

private data class OtherMenuItem(
    val destination: ZenoDestination,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accentColor: Color,
    val badgeCount: Int = 0
)

@Composable
fun OtherScreen(
    unreadNotificationCount: Int,
    subscriptionCount: Int,
    onNavigate: (ZenoDestination) -> Unit
) {
    val items = listOf(
        OtherMenuItem(
            destination = ZenoDestination.ACCOUNT,
            title = "Account",
            subtitle = "Account ID, recovery key & notifications",
            icon = Icons.Rounded.AccountCircle,
            accentColor = NeonCyan,
            badgeCount = unreadNotificationCount
        ),
        OtherMenuItem(
            destination = ZenoDestination.SUBSCRIPTIONS,
            title = "Subs",
            subtitle = if (subscriptionCount > 0) "$subscriptionCount subscription source(s) saved" else "Manage remote subscription links",
            icon = Icons.Rounded.CloudSync,
            accentColor = ElectricBlue
        ),
        OtherMenuItem(
            destination = ZenoDestination.LOGS,
            title = "Logs",
            subtitle = "Real-time Xray Core & tunnel diagnostics",
            icon = Icons.Rounded.Terminal,
            accentColor = CyberPurple
        ),
        OtherMenuItem(
            destination = ZenoDestination.SETTINGS,
            title = "Settings",
            subtitle = "DNS, routing, split tunneling & system tweaks",
            icon = Icons.Rounded.Tune,
            accentColor = NeonCyan
        ),
        OtherMenuItem(
            destination = ZenoDestination.ABOUT,
            title = "About",
            subtitle = "ZENO VPN build info & developer links",
            icon = Icons.Rounded.Info,
            accentColor = ElectricBlue
        )
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        ScreenHeader(
            title = "Other",
            subtitle = "Account, subscriptions, logs & app tools"
        )

        items.forEach { item ->
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .clickable { onNavigate(item.destination) },
                cornerRadius = 18.dp
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        item.accentColor.copy(alpha = 0.24f),
                                        CyberPurple.copy(alpha = 0.18f)
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.title,
                            tint = item.accentColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(14.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (item.badgeCount > 0) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Badge(
                                    containerColor = NeonCyan,
                                    contentColor = SpaceBlack
                                ) {
                                    Text(item.badgeCount.coerceAtMost(99).toString())
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = item.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }

                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = TextSecondary
                    )
                }
            }
        }
    }
}
