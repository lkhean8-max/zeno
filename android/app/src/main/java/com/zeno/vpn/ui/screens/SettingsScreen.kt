package com.zeno.vpn.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zeno.vpn.R
import com.zeno.vpn.data.model.AppSettings
import com.zeno.vpn.data.model.ConnectionStatus
import com.zeno.vpn.ui.components.GlassCard
import com.zeno.vpn.ui.theme.*
import com.zeno.vpn.util.RootHotspotManager
import kotlinx.coroutines.launch

private data class TextPromptSpec(
    val title: String,
    val subtitle: String,
    val currentValue: String,
    val onSave: (String) -> Unit
)

private data class ChoicePromptSpec(
    val title: String,
    val options: List<String>,
    val selected: String,
    val onSelect: (String) -> Unit
)

@Composable
fun SettingsScreen(
    settings: AppSettings,
    connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    onUpdateSettings: (AppSettings) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var uiExpanded by remember { mutableStateOf(true) }
    var vpnExpanded by remember { mutableStateOf(true) }
    var coreExpanded by remember { mutableStateOf(true) }
    var muxExpanded by remember { mutableStateOf(false) }
    var fragmentExpanded by remember { mutableStateOf(false) }
    var observatoryExpanded by remember { mutableStateOf(false) }
    var advancedExpanded by remember { mutableStateOf(true) }
    var modeExpanded by remember { mutableStateOf(true) }

    var rootStatusMsg by remember { mutableStateOf<String?>(null) }
    var textPrompt by remember { mutableStateOf<TextPromptSpec?>(null) }
    var choicePrompt by remember { mutableStateOf<ChoicePromptSpec?>(null) }

    if (textPrompt != null) {
        val spec = textPrompt!!
        var draft by remember(spec) { mutableStateOf(spec.currentValue) }
        AlertDialog(
            onDismissRequest = { textPrompt = null },
            containerColor = DeepNavy,
            title = { Text(spec.title, color = TextPrimary, style = MaterialTheme.typography.titleMedium) },
            text = {
                Column {
                    if (spec.subtitle.isNotBlank()) {
                        Text(spec.subtitle, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        spec.onSave(draft.trim())
                        textPrompt = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NeonCyan)
                ) {
                    Text("Save", color = SpaceBlack, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { textPrompt = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    if (choicePrompt != null) {
        val spec = choicePrompt!!
        AlertDialog(
            onDismissRequest = { choicePrompt = null },
            containerColor = DeepNavy,
            title = { Text(spec.title, color = TextPrimary, style = MaterialTheme.typography.titleMedium) },
            text = {
                Column {
                    spec.options.forEach { opt ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    spec.onSelect(opt)
                                    choicePrompt = null
                                }
                                .padding(vertical = 10.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = opt == spec.selected,
                                onClick = {
                                    spec.onSelect(opt)
                                    choicePrompt = null
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = NeonCyan)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(opt, color = TextPrimary, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choicePrompt = null }) {
                    Text("Close", color = NeonCyan)
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        // Branded Liquid Glass Header with Logo
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(id = R.drawable.zeno_logo),
                contentDescription = "ZENO VPN Logo",
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.dp, NeonCyan.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TextPrimary
                )
                Text(
                    text = "UI, Xray Core, Hev TUN, DNS & Root controls",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }

        // 1. UI SETTINGS
        GlassSectionCard(
            title = "UI Settings",
            icon = Icons.Rounded.Palette,
            accent = NeonCyan,
            expanded = uiExpanded,
            onToggleExpand = { uiExpanded = !uiExpanded }
        ) {
            GlassSwitchRow(
                title = "Enable speed display",
                subtitle = "Show current speeds in the notification. Indicates proxy vs direct traffic.",
                checked = settings.enableSpeedDisplay,
                onCheckedChange = { onUpdateSettings(settings.copy(enableSpeedDisplay = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Delete config confirmation",
                subtitle = "Require a second confirmation before deleting a server profile",
                checked = settings.deleteConfigConfirmation,
                onCheckedChange = { onUpdateSettings(settings.copy(deleteConfigConfirmation = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Use two-column layout",
                subtitle = "Display the profile list in two columns to fit more nodes on screen",
                checked = settings.twoColumnLayout,
                onCheckedChange = { onUpdateSettings(settings.copy(twoColumnLayout = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Show an All group tab",
                subtitle = "Combine profiles from every subscription group in one tab",
                checked = settings.showAllGroupTab,
                onCheckedChange = { onUpdateSettings(settings.copy(showAllGroupTab = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Enable dynamic color",
                subtitle = "Only works on Android 12+ devices",
                checked = settings.enableDynamicColor,
                onCheckedChange = { onUpdateSettings(settings.copy(enableDynamicColor = it)) }
            )
            GlassDivider()
            GlassValueRow(
                title = "Language",
                value = settings.language,
                onClick = {
                    choicePrompt = ChoicePromptSpec(
                        title = "Language",
                        options = listOf("auto", "English", "ភាសាខ្មែរ (Khmer)", "简体中文"),
                        selected = settings.language,
                        onSelect = { onUpdateSettings(settings.copy(language = it)) }
                    )
                }
            )
            GlassDivider()
            GlassValueRow(
                title = "UI mode settings",
                value = settings.uiMode,
                onClick = {
                    choicePrompt = ChoicePromptSpec(
                        title = "UI Mode",
                        options = listOf("Dark (Liquid Glass)", "Follow system", "AMOLED Pitch Black"),
                        selected = settings.uiMode,
                        onSelect = { onUpdateSettings(settings.copy(uiMode = it)) }
                    )
                }
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 2. VPN SETTINGS
        GlassSectionCard(
            title = "VPN Settings",
            icon = Icons.Rounded.VpnLock,
            accent = ElectricBlue,
            expanded = vpnExpanded,
            onToggleExpand = { vpnExpanded = !vpnExpanded }
        ) {
            GlassSwitchRow(
                title = "Gaming Low-Ping Mode (XUDP)",
                subtitle = "Low-jitter buffers and TCP_NODELAY for mobile games",
                checked = settings.gamingLowPing,
                onCheckedChange = { onUpdateSettings(settings.copy(gamingLowPing = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Enable IPv6",
                subtitle = "Add IPv6 address and routes to the VPN interface",
                checked = settings.enableIpv6,
                onCheckedChange = { onUpdateSettings(settings.copy(enableIpv6 = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Prefer IPv6",
                subtitle = "Prefer IPv6 addresses when resolving domain names",
                checked = settings.preferIpv6,
                onCheckedChange = { onUpdateSettings(settings.copy(preferIpv6 = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Enable local DNS",
                subtitle = "DNS processed by core's DNS module (recommended for LAN/geo bypass)",
                checked = settings.enableLocalDns,
                onCheckedChange = { onUpdateSettings(settings.copy(enableLocalDns = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Enable FakeDNS",
                subtitle = "Returns synthetic IP addresses for faster lookups (may affect some apps)",
                checked = settings.enableFakeDns,
                onCheckedChange = { onUpdateSettings(settings.copy(enableFakeDns = it)) }
            )
            GlassDivider()
            GlassValueRow(
                title = "VPN DNS (IPv4/IPv6 only)",
                value = settings.dnsPrimary,
                onClick = {
                    textPrompt = TextPromptSpec(
                        title = "VPN DNS (IPv4/IPv6)",
                        subtitle = "Primary DNS resolver IP used by TUN interface",
                        currentValue = settings.dnsPrimary,
                        onSave = { if (it.isNotBlank()) onUpdateSettings(settings.copy(dnsPrimary = it)) }
                    )
                }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Add HTTP proxy to VPN",
                subtitle = "Allow browsers and supported apps to use HTTP proxy directly (Android 10+)",
                checked = settings.addHttpProxyToVpn,
                onCheckedChange = { onUpdateSettings(settings.copy(addHttpProxyToVpn = it)) }
            )
            GlassDivider()
            GlassValueRow(
                title = "Bypass LAN in VPN mode",
                value = if (settings.bypassLan) "Bypass" else "Proxy all traffic",
                onClick = {
                    choicePrompt = ChoicePromptSpec(
                        title = "Bypass LAN in VPN mode",
                        options = listOf("Bypass", "Proxy all traffic"),
                        selected = if (settings.bypassLan) "Bypass" else "Proxy all traffic",
                        onSelect = { onUpdateSettings(settings.copy(bypassLan = it == "Bypass")) }
                    )
                }
            )
            GlassDivider()
            GlassValueRow(
                title = "VPN Interface Address",
                value = settings.vpnInterfaceAddress,
                onClick = {
                    choicePrompt = ChoicePromptSpec(
                        title = "VPN Interface Address",
                        options = listOf("10.10.14.x", "172.19.0.x", "198.18.0.x"),
                        selected = settings.vpnInterfaceAddress,
                        onSelect = { onUpdateSettings(settings.copy(vpnInterfaceAddress = it)) }
                    )
                }
            )
            GlassDivider()
            GlassValueRow(
                title = "VPN MTU (default 1500)",
                value = settings.mtu.toString(),
                onClick = {
                    textPrompt = TextPromptSpec(
                        title = "VPN MTU",
                        subtitle = "Default is 1500 (use 1280-1420 if mobile data drops packets)",
                        currentValue = settings.mtu.toString(),
                        onSave = {
                            val parsed = it.toIntOrNull()
                            if (parsed != null && parsed in 1200..9000) {
                                onUpdateSettings(settings.copy(mtu = parsed))
                            }
                        }
                    )
                }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Use Hev TUN",
                subtitle = "When enabled, TUN uses hev-socks5-tunnel; otherwise uses xray-core",
                checked = settings.useHevTun,
                onCheckedChange = { onUpdateSettings(settings.copy(useHevTun = it)) }
            )
            GlassDivider()
            GlassValueRow(
                title = "Hev TUN log level",
                value = settings.hevTunLogLevel,
                onClick = {
                    choicePrompt = ChoicePromptSpec(
                        title = "Hev TUN log level",
                        options = listOf("debug", "info", "warn", "error", "none"),
                        selected = settings.hevTunLogLevel,
                        onSelect = { onUpdateSettings(settings.copy(hevTunLogLevel = it)) }
                    )
                }
            )
            GlassDivider()
            GlassValueRow(
                title = "Hev TUN read/write timeout (TCP/UDP)",
                value = settings.hevTunTimeout,
                onClick = {
                    textPrompt = TextPromptSpec(
                        title = "Hev TUN Timeout (seconds)",
                        subtitle = "Format: TCP,UDP (defaults: 300,60)",
                        currentValue = settings.hevTunTimeout,
                        onSave = { if (it.isNotBlank()) onUpdateSettings(settings.copy(hevTunTimeout = it)) }
                    )
                }
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 3. CORE SETTINGS
        GlassSectionCard(
            title = "Core Settings",
            icon = Icons.Rounded.Memory,
            accent = CyberPurple,
            expanded = coreExpanded,
            onToggleExpand = { coreExpanded = !coreExpanded }
        ) {
            GlassSwitchRow(
                title = "Enable Sniffing",
                subtitle = "Detect destination domains from traffic (enabled by default)",
                checked = settings.enableSniffing,
                onCheckedChange = { onUpdateSettings(settings.copy(enableSniffing = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Enable routeOnly",
                subtitle = "Use sniffed domain name for routing only and keep target address as IP",
                checked = settings.enableRouteOnly,
                onCheckedChange = { onUpdateSettings(settings.copy(enableRouteOnly = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Enable local proxy",
                subtitle = "Provides local SOCKS5/HTTP inbound for subscription & app actions",
                checked = settings.enableLocalProxy,
                onCheckedChange = { onUpdateSettings(settings.copy(enableLocalProxy = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Allow connections from the LAN",
                subtitle = "Other devices can connect via your IP address on trusted networks",
                checked = settings.allowLanConnections,
                onCheckedChange = { onUpdateSettings(settings.copy(allowLanConnections = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Enable dynamic local proxy port",
                subtitle = "Use a random local proxy port for each inbound",
                checked = settings.dynamicLocalProxyPort,
                onCheckedChange = { onUpdateSettings(settings.copy(dynamicLocalProxyPort = it)) }
            )
            GlassDivider()
            GlassValueRow(
                title = "Local proxy port",
                value = settings.localProxyPort.toString(),
                onClick = {
                    textPrompt = TextPromptSpec(
                        title = "Local proxy port",
                        subtitle = "Default: 10808",
                        currentValue = settings.localProxyPort.toString(),
                        onSave = {
                            val port = it.toIntOrNull()
                            if (port != null && port in 1024..65535) {
                                onUpdateSettings(settings.copy(localProxyPort = port))
                            }
                        }
                    )
                }
            )
            GlassDivider()
            GlassValueRow(
                title = "Local proxy username (optional)",
                value = settings.localProxyUsername.ifBlank { "Not set" },
                onClick = {
                    textPrompt = TextPromptSpec(
                        title = "Local proxy username",
                        subtitle = "Leave blank for no authentication",
                        currentValue = settings.localProxyUsername,
                        onSave = { onUpdateSettings(settings.copy(localProxyUsername = it)) }
                    )
                }
            )
            GlassDivider()
            GlassValueRow(
                title = "Local proxy password (optional)",
                value = if (settings.localProxyPassword.isBlank()) "Not set" else "••••••••",
                onClick = {
                    textPrompt = TextPromptSpec(
                        title = "Local proxy password",
                        subtitle = "Leave blank for no authentication",
                        currentValue = settings.localProxyPassword,
                        onSave = { onUpdateSettings(settings.copy(localProxyPassword = it)) }
                    )
                }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "SOCKS5 UDP",
                subtitle = "Enable UDP relay over local SOCKS5 inbound",
                checked = settings.socks5Udp,
                onCheckedChange = { onUpdateSettings(settings.copy(socks5Udp = it)) }
            )
            GlassDivider()
            GlassValueRow(
                title = "Remote DNS (UDP/TCP/HTTPS/QUIC)",
                value = settings.remoteDns,
                onClick = {
                    textPrompt = TextPromptSpec(
                        title = "Remote DNS",
                        subtitle = "e.g. https://cloudflare-dns.com/dns-query or 1.1.1.1",
                        currentValue = settings.remoteDns,
                        onSave = { if (it.isNotBlank()) onUpdateSettings(settings.copy(remoteDns = it)) }
                    )
                }
            )
            GlassDivider()
            GlassValueRow(
                title = "Direct DNS (optional)",
                value = settings.directDns.ifBlank { "Not set" },
                onClick = {
                    textPrompt = TextPromptSpec(
                        title = "Direct DNS",
                        subtitle = "Used for direct/bypassed domains (e.g. 223.5.5.5 or 8.8.8.8)",
                        currentValue = settings.directDns,
                        onSave = { onUpdateSettings(settings.copy(directDns = it)) }
                    )
                }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "DNS Parallel Query",
                subtitle = "Query multiple DNS servers in parallel and use fastest response",
                checked = settings.dnsParallelQuery,
                onCheckedChange = { onUpdateSettings(settings.copy(dnsParallelQuery = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "DNS Serve Stale",
                subtitle = "Use cached expired DNS entries immediately while refreshing",
                checked = settings.dnsServeStale,
                onCheckedChange = { onUpdateSettings(settings.copy(dnsServeStale = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Validate Region",
                subtitle = "Check region of local DNS results and fall back to remote DNS on mismatch",
                checked = settings.validateRegion,
                onCheckedChange = { onUpdateSettings(settings.copy(validateRegion = it)) }
            )
            GlassDivider()
            GlassValueRow(
                title = "DNS host mappings (domain:address,...)",
                value = settings.dnsHostMappings.ifBlank { "None" },
                onClick = {
                    textPrompt = TextPromptSpec(
                        title = "DNS host mappings",
                        subtitle = "Format: example.com:1.2.3.4,dns.google:8.8.8.8",
                        currentValue = settings.dnsHostMappings,
                        onSave = { onUpdateSettings(settings.copy(dnsHostMappings = it)) }
                    )
                }
            )
            GlassDivider()
            GlassValueRow(
                title = "Log Level",
                value = settings.coreLogLevel,
                onClick = {
                    choicePrompt = ChoicePromptSpec(
                        title = "Core Log Level",
                        options = listOf("debug", "info", "warning", "error", "none"),
                        selected = settings.coreLogLevel,
                        onSelect = { onUpdateSettings(settings.copy(coreLogLevel = it)) }
                    )
                }
            )
            GlassDivider()
            GlassValueRow(
                title = "Outbound domain resolution",
                value = settings.outboundDomainResolution,
                onClick = {
                    choicePrompt = ChoicePromptSpec(
                        title = "Outbound domain resolution",
                        options = listOf("Resolve and add to DNS Hosts", "AsIs", "UseIP", "UseIPv4", "UseIPv6"),
                        selected = settings.outboundDomainResolution,
                        onSelect = { onUpdateSettings(settings.copy(outboundDomainResolution = it)) }
                    )
                }
            )
            GlassDivider()
            GlassValueRow(
                title = "Port Hopping Interval (seconds or min-max)",
                value = settings.portHoppingInterval,
                onClick = {
                    textPrompt = TextPromptSpec(
                        title = "Port Hopping Interval",
                        subtitle = "Default: 30",
                        currentValue = settings.portHoppingInterval,
                        onSave = { if (it.isNotBlank()) onUpdateSettings(settings.copy(portHoppingInterval = it)) }
                    )
                }
            )
            GlassDivider()

            // Nested Sub-Accordions: Mux / Fragment / Observatory
            SubAccordionHeader(title = "Mux Settings", expanded = muxExpanded) { muxExpanded = !muxExpanded }
            AnimatedVisibility(visible = muxExpanded) {
                Column(modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)) {
                    GlassSwitchRow(
                        title = "Enable Mux",
                        subtitle = "Multiplex multiple TCP streams over a single connection",
                        checked = settings.enableMux,
                        onCheckedChange = { onUpdateSettings(settings.copy(enableMux = it)) }
                    )
                    GlassValueRow(
                        title = "Mux Concurrency",
                        value = settings.muxConcurrency.toString(),
                        onClick = {
                            textPrompt = TextPromptSpec(
                                title = "Mux Concurrency",
                                subtitle = "Max sub-connections per tunnel (default: 8)",
                                currentValue = settings.muxConcurrency.toString(),
                                onSave = {
                                    val c = it.toIntOrNull()
                                    if (c != null && c in 1..128) onUpdateSettings(settings.copy(muxConcurrency = c))
                                }
                            )
                        }
                    )
                }
            }

            SubAccordionHeader(title = "Fragment Settings", expanded = fragmentExpanded) { fragmentExpanded = !fragmentExpanded }
            AnimatedVisibility(visible = fragmentExpanded) {
                Column(modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)) {
                    GlassSwitchRow(
                        title = "Enable TLS Fragment",
                        subtitle = "Split TLS ClientHello packets to bypass SNI DPI filtering",
                        checked = settings.enableFragment,
                        onCheckedChange = { onUpdateSettings(settings.copy(enableFragment = it)) }
                    )
                    GlassValueRow(
                        title = "Fragment Packets / Length / Interval",
                        value = "${settings.fragmentPackets} • ${settings.fragmentLength} • ${settings.fragmentInterval}ms",
                        onClick = {
                            textPrompt = TextPromptSpec(
                                title = "Fragment Length (min-max)",
                                subtitle = "Default: 10-20",
                                currentValue = settings.fragmentLength,
                                onSave = { if (it.isNotBlank()) onUpdateSettings(settings.copy(fragmentLength = it)) }
                            )
                        }
                    )
                }
            }

            SubAccordionHeader(title = "Observatory Settings", expanded = observatoryExpanded) { observatoryExpanded = !observatoryExpanded }
            AnimatedVisibility(visible = observatoryExpanded) {
                Column(modifier = Modifier.padding(start = 8.dp, bottom = 4.dp)) {
                    GlassSwitchRow(
                        title = "Enable Observatory",
                        subtitle = "Continuously probe outbound nodes for automatic failover",
                        checked = settings.enableObservatory,
                        onCheckedChange = { onUpdateSettings(settings.copy(enableObservatory = it)) }
                    )
                    GlassValueRow(
                        title = "Probe Interval",
                        value = settings.observatoryProbeInterval,
                        onClick = {
                            textPrompt = TextPromptSpec(
                                title = "Observatory Probe Interval",
                                subtitle = "Default: 60s",
                                currentValue = settings.observatoryProbeInterval,
                                onSave = { if (it.isNotBlank()) onUpdateSettings(settings.copy(observatoryProbeInterval = it)) }
                            )
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 4. ADVANCED SETTINGS
        GlassSectionCard(
            title = "Advanced Settings",
            icon = Icons.Rounded.Tune,
            accent = NeonCyan,
            expanded = advancedExpanded,
            onToggleExpand = { advancedExpanded = !advancedExpanded }
        ) {
            GlassSwitchRow(
                title = "Connect after device boot",
                subtitle = "Automatically connect to the selected server after device startup",
                checked = settings.connectAfterBoot,
                onCheckedChange = { onUpdateSettings(settings.copy(connectAfterBoot = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Auto Reconnect",
                subtitle = "Restore tunnel automatically on Wi-Fi / 4G network switch",
                checked = settings.autoReconnect,
                onCheckedChange = { onUpdateSettings(settings.copy(autoReconnect = it)) }
            )
            GlassDivider()
            GlassValueRow(
                title = "System VPN settings",
                value = "Open Android VPN settings for Always-on VPN",
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
            )
            GlassDivider()
            GlassValueRow(
                title = "Real delay test URL",
                value = settings.realDelayTestUrl,
                onClick = {
                    textPrompt = TextPromptSpec(
                        title = "Real delay test URL",
                        subtitle = "Default: https://www.gstatic.com/generate_204",
                        currentValue = settings.realDelayTestUrl,
                        onSave = { if (it.isNotBlank()) onUpdateSettings(settings.copy(realDelayTestUrl = it)) }
                    )
                }
            )
            GlassDivider()
            GlassValueRow(
                title = "Concurrent real-delay tests",
                value = settings.concurrentDelayTests.toString(),
                onClick = {
                    textPrompt = TextPromptSpec(
                        title = "Concurrent real-delay tests",
                        subtitle = "Default: 16",
                        currentValue = settings.concurrentDelayTests.toString(),
                        onSave = {
                            val n = it.toIntOrNull()
                            if (n != null && n in 1..64) onUpdateSettings(settings.copy(concurrentDelayTests = n))
                        }
                    )
                }
            )
            GlassDivider()
            GlassValueRow(
                title = "Current connection info test URL",
                value = settings.connectionInfoTestUrl,
                onClick = {
                    textPrompt = TextPromptSpec(
                        title = "Connection info test URL",
                        subtitle = "Default: https://api.ip.sb/geoip",
                        currentValue = settings.connectionInfoTestUrl,
                        onSave = { if (it.isNotBlank()) onUpdateSettings(settings.copy(connectionInfoTestUrl = it)) }
                    )
                }
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 5. MODE SETTINGS (VPN / ROOT / TETHERING)
        GlassSectionCard(
            title = "Mode Settings",
            icon = Icons.Rounded.AdminPanelSettings,
            accent = CyberPurple,
            expanded = modeExpanded,
            onToggleExpand = { modeExpanded = !modeExpanded }
        ) {
            GlassValueRow(
                title = "Mode",
                value = settings.tunnelMode,
                onClick = {
                    choicePrompt = ChoicePromptSpec(
                        title = "Tunnel Mode",
                        options = listOf("VPN", "Proxy Only"),
                        selected = settings.tunnelMode,
                        onSelect = { onUpdateSettings(settings.copy(tunnelMode = it)) }
                    )
                }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Enable root mode (root users)",
                subtitle = "Use Magisk/KernelSU su access for transparent proxying instead of Android VPN service",
                checked = settings.enableRootMode,
                onCheckedChange = { onUpdateSettings(settings.copy(enableRootMode = it)) }
            )
            GlassDivider()
            GlassSwitchRow(
                title = "Share VPN with LAN / tethered devices (root users)",
                subtitle = "Route traffic from Wi-Fi hotspot and USB tethering through tun0",
                checked = settings.rootHotspotShare,
                onCheckedChange = { enabled ->
                    onUpdateSettings(settings.copy(rootHotspotShare = enabled))
                    scope.launch {
                        val res = if (enabled) {
                            if (connectionStatus == ConnectionStatus.CONNECTED) {
                                RootHotspotManager.enableHotspotVpnShare("tun0")
                            } else {
                                RootHotspotManager.RootResult(
                                    true,
                                    "Enabled. Turn on Hotspot, then connect VPN (su permission will be requested)."
                                )
                            }
                        } else {
                            RootHotspotManager.disableHotspotVpnShare("tun0")
                        }
                        rootStatusMsg = res.message
                    }
                }
            )
            if (!rootStatusMsg.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = rootStatusMsg!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = NeonCyan
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun GlassSectionCard(
    title: String,
    icon: ImageVector,
    accent: Color,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    GlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggleExpand() }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(accent.copy(alpha = 0.25f), CyberPurple.copy(alpha = 0.18f))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(imageVector = icon, contentDescription = title, tint = accent, modifier = Modifier.size(19.dp))
            }
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = accent,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = TextSecondary
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(top = 12.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun SubAccordionHeader(
    title: String,
    expanded: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = NeonCyan,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
            contentDescription = null,
            tint = TextSecondary
        )
    }
}

@Composable
private fun GlassSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = SpaceBlack,
                checkedTrackColor = NeonCyan,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = DeepNavy
            )
        )
    }
}

@Composable
private fun GlassValueRow(
    title: String,
    value: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = value, style = MaterialTheme.typography.bodySmall, color = NeonCyan)
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = TextSecondary,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun GlassDivider() {
    HorizontalDivider(
        color = GlassBorderSubtle,
        modifier = Modifier.padding(vertical = 4.dp)
    )
}
