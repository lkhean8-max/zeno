package com.zeno.vpn.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.zeno.vpn.BuildConfig
import com.zeno.vpn.ui.components.GlassCard
import com.zeno.vpn.ui.components.ScreenHeader
import com.zeno.vpn.ui.theme.*

@Composable
fun AboutScreen() {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
    ) {
        ScreenHeader(
            title = "About",
            subtitle = "Application & protocol engine details"
        )

        GlassCard(modifier = Modifier.fillMaxWidth(), highlighted = true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = "ZENO VPN",
                    tint = NeonCyan,
                    modifier = Modifier.size(40.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text("ZENO VPN", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                    Text(
                        text = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Modern Android VpnService client built with Kotlin, Jetpack Compose, and Xray-core. Supports XHTTP, Reality, WebSocket, gRPC, VMess, Trojan, Shadowsocks, and rooted hotspot sharing.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )
            Spacer(modifier = Modifier.height(14.dp))
            Button(
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/Fuji_Zeno"))
                    context.startActivity(intent)
                },
                colors = ButtonDefaults.buttonColors(containerColor = NeonCyan),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.Send, contentDescription = null, tint = SpaceBlack)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Contact Admin @Fuji_Zeno", color = SpaceBlack)
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("SUPPORTED PROTOCOLS", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
            Spacer(modifier = Modifier.height(8.dp))
            Text("• VLESS (XHTTP / TCP / WS / gRPC / Reality / TLS)", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text("• VMess (Standard JSON URI)", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text("• Trojan (TLS / WebSocket / gRPC)", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text("• Shadowsocks (SIP002 URI)", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text("• WireGuard (.conf / wg://)", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
        }
    }
}
