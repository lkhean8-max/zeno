package com.zeno.vpn.data.model

enum class ConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    DISCONNECTING,
    ERROR
}

data class VpnTrafficStats(
    val downloadBytes: Long = 0L,
    val uploadBytes: Long = 0L,
    val downloadSpeedBytesPerSec: Long = 0L,
    val uploadSpeedBytesPerSec: Long = 0L
)

data class AppSettings(
    // Core existing fields
    val dnsPrimary: String = "1.1.1.1",
    val dnsSecondary: String = "8.8.8.8",
    val enableIpv6: Boolean = false,
    val bypassLan: Boolean = true,
    val autoReconnect: Boolean = true,
    val gamingLowPing: Boolean = true,
    val rootHotspotShare: Boolean = false,
    val routingMode: String = "Global Proxy",
    val mtu: Int = 1500,

    // UI Settings
    val enableSpeedDisplay: Boolean = true,
    val deleteConfigConfirmation: Boolean = true,
    val twoColumnLayout: Boolean = false,
    val showAllGroupTab: Boolean = true,
    val enableDynamicColor: Boolean = false,
    val language: String = "auto",
    val uiMode: String = "Dark (Liquid Glass)",

    // VPN Settings
    val preferIpv6: Boolean = false,
    val enableLocalDns: Boolean = true,
    val enableFakeDns: Boolean = false,
    val addHttpProxyToVpn: Boolean = false,
    val vpnInterfaceAddress: String = "10.10.14.x",
    val useHevTun: Boolean = true,
    val hevTunLogLevel: String = "warn",
    val hevTunTimeout: String = "300,60",

    // Core Settings
    val enableSniffing: Boolean = true,
    val enableRouteOnly: Boolean = false,
    val enableLocalProxy: Boolean = true,
    val allowLanConnections: Boolean = false,
    val dynamicLocalProxyPort: Boolean = false,
    val localProxyPort: Int = 10808,
    val localProxyUsername: String = "",
    val localProxyPassword: String = "",
    val socks5Udp: Boolean = true,
    val remoteDns: String = "https://cloudflare-dns.com/dns-query",
    val directDns: String = "223.5.5.5",
    val dnsParallelQuery: Boolean = false,
    val dnsServeStale: Boolean = false,
    val validateRegion: Boolean = true,
    val dnsHostMappings: String = "",
    val coreLogLevel: String = "warning",
    val outboundDomainResolution: String = "Resolve and add to DNS Hosts",
    val portHoppingInterval: String = "30",
    val enableMux: Boolean = false,
    val muxConcurrency: Int = 8,
    val enableFragment: Boolean = false,
    val fragmentPackets: String = "tlshello",
    val fragmentLength: String = "10-20",
    val fragmentInterval: String = "10-20",
    val enableObservatory: Boolean = false,
    val observatoryProbeInterval: String = "60s",

    // Advanced Settings
    val connectAfterBoot: Boolean = false,
    val realDelayTestUrl: String = "https://www.gstatic.com/generate_204",
    val concurrentDelayTests: Int = 16,
    val connectionInfoTestUrl: String = "https://api.ip.sb/geoip",

    // Mode Settings
    val tunnelMode: String = "VPN",
    val enableRootMode: Boolean = false
)
