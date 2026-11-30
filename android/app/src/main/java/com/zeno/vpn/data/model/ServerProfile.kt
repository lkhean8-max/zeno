package com.zeno.vpn.data.model

import java.util.UUID

enum class VpnProtocol(val displayName: String) {
    VLESS("VLESS"),
    VMESS("VMess"),
    TROJAN("Trojan"),
    SHADOWSOCKS("Shadowsocks"),
    WIREGUARD("WireGuard");

    companion object {
        fun fromScheme(scheme: String): VpnProtocol? = when (scheme.lowercase()) {
            "vless" -> VLESS
            "vmess" -> VMESS
            "trojan" -> TROJAN
            "ss", "shadowsocks" -> SHADOWSOCKS
            "wg", "wireguard" -> WIREGUARD
            else -> null
        }
    }
}

data class ServerProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val protocol: VpnProtocol,
    val address: String,
    val port: Int,
    val network: String = "tcp",
    val security: String = "none",
    val sni: String = "",
    val rawUri: String,
    val subscriptionId: String? = null,
    val latencyMs: Int? = null,
    val isLocked: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)
