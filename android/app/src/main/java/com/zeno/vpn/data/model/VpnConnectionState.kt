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
    val dnsPrimary: String = "1.1.1.1",
    val dnsSecondary: String = "8.8.8.8",
    val enableIpv6: Boolean = false,
    val bypassLan: Boolean = true,
    val autoReconnect: Boolean = true,
    val gamingLowPing: Boolean = true,
    val rootHotspotShare: Boolean = false,
    val routingMode: String = "Global Proxy",
    val mtu: Int = 1500
)
