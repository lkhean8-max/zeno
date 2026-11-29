package com.zeno.vpn.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object RootHotspotManager {
    private const val ROUTE_TABLE = "5000"
    private const val RULE_PRIORITY = "15000"

    data class RootResult(
        val success: Boolean,
        val message: String
    )

    suspend fun enableHotspotVpnShare(tunInterface: String = "tun0"): RootResult =
        withContext(Dispatchers.IO) {
            val script = """
                set -e
                sysctl -w net.ipv4.ip_forward=1 >/dev/null 2>&1 || true

                # Remove any stale ZENO rules first
                while ip rule del pref $RULE_PRIORITY >/dev/null 2>&1; do :; done
                ip route flush table $ROUTE_TABLE >/dev/null 2>&1 || true

                # Route all packets entering from Wi-Fi hotspot / USB tether interfaces into table 5000
                for IFACE in ap0 softap0 swlan0 wlan1 wlan2 rndis0 usb0 ncm0; do
                    if [ -d "/sys/class/net/${'$'}IFACE" ]; then
                        ip rule add pref $RULE_PRIORITY iif "${'$'}IFACE" lookup $ROUTE_TABLE 2>/dev/null || true
                    fi
                done

                ip route replace default dev $tunInterface table $ROUTE_TABLE

                # NAT masquerade & forwarding between tether and tun0
                iptables -t nat -C POSTROUTING -o $tunInterface -j MASQUERADE 2>/dev/null || \
                    iptables -t nat -I POSTROUTING 1 -o $tunInterface -j MASQUERADE
                iptables -C FORWARD -o $tunInterface -j ACCEPT 2>/dev/null || \
                    iptables -I FORWARD 1 -o $tunInterface -j ACCEPT
                iptables -C FORWARD -i $tunInterface -m state --state RELATED,ESTABLISHED -j ACCEPT 2>/dev/null || \
                    iptables -I FORWARD 1 -i $tunInterface -m state --state RELATED,ESTABLISHED -j ACCEPT
            """.trimIndent()

            runRootCommand(script, "Root Hotspot VPN Share enabled on $tunInterface.")
        }

    suspend fun disableHotspotVpnShare(tunInterface: String = "tun0"): RootResult =
        withContext(Dispatchers.IO) {
            val script = """
                while ip rule del pref $RULE_PRIORITY >/dev/null 2>&1; do :; done
                ip route flush table $ROUTE_TABLE >/dev/null 2>&1 || true
                iptables -t nat -D POSTROUTING -o $tunInterface -j MASQUERADE 2>/dev/null || true
                iptables -D FORWARD -o $tunInterface -j ACCEPT 2>/dev/null || true
                iptables -D FORWARD -i $tunInterface -m state --state RELATED,ESTABLISHED -j ACCEPT 2>/dev/null || true
            """.trimIndent()

            runRootCommand(script, "Root Hotspot VPN Share rules cleaned up.")
        }

    private fun runRootCommand(script: String, successMsg: String): RootResult {
        return try {
            val process = ProcessBuilder("su", "-c", script)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().readText().trim()
            val exitCode = process.waitFor()
            if (exitCode == 0) {
                VpnLogStore.info("ROOT", successMsg)
                RootResult(true, successMsg)
            } else {
                val err = "Root shell denied or failed (exit $exitCode): ${output.ifBlank { "No su binary or permission denied" }}"
                VpnLogStore.error("ROOT", err)
                RootResult(false, err)
            }
        } catch (e: Exception) {
            val err = "Root unavailable: ${e.message ?: "su not found"}"
            VpnLogStore.error("ROOT", err)
            RootResult(false, err)
        }
    }
}
