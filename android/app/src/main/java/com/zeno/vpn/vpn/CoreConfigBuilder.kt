package com.zeno.vpn.vpn

import android.util.Base64
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.zeno.vpn.data.model.AppSettings
import com.zeno.vpn.data.model.ServerProfile
import com.zeno.vpn.data.model.VpnProtocol
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object CoreConfigBuilder {
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    fun buildXrayConfigJson(
        server: ServerProfile,
        settings: AppSettings,
        socksPort: Int = 10808
    ): String {
        val proxyOutbound = when (server.protocol) {
            VpnProtocol.VLESS -> buildVlessOutbound(server, settings)
            VpnProtocol.VMESS -> buildVmessOutbound(server, settings)
            VpnProtocol.TROJAN -> buildTrojanOutbound(server, settings)
            VpnProtocol.SHADOWSOCKS -> buildShadowsocksOutbound(server)
            VpnProtocol.WIREGUARD -> buildWireGuardOutbound(server)
        }

        // Smaller bufferSize (128 KB) in Gaming Mode prevents bufferbloat queuing delay on UDP packets
        val bufferKb = if (settings.gamingLowPing) 128 else 512

        val root = linkedMapOf<String, Any>(
            "log" to mapOf("loglevel" to "info"),
            "policy" to mapOf(
                "levels" to mapOf(
                    "0" to mapOf(
                        "handshake" to 4,
                        "connIdle" to 300,
                        "uplinkOnly" to 1,
                        "downlinkOnly" to 1,
                        "bufferSize" to bufferKb
                    )
                ),
                "system" to mapOf(
                    "statsInboundUplink" to false,
                    "statsInboundDownlink" to false
                )
            ),
            "dns" to mapOf(
                "servers" to listOf(settings.dnsPrimary, settings.dnsSecondary),
                "queryStrategy" to if (settings.enableIpv6) "UseIP" else "UseIPv4"
            ),
            "inbounds" to listOf(
                mapOf(
                    "tag" to "socks-in",
                    "port" to socksPort,
                    "listen" to "127.0.0.1",
                    "protocol" to "socks",
                    "sniffing" to mapOf(
                        "enabled" to true,
                        "destOverride" to listOf("http", "tls", "quic"),
                        "routeOnly" to true
                    ),
                    "settings" to mapOf(
                        "auth" to "noauth",
                        "udp" to true
                    )
                )
            ),
            "outbounds" to listOf(
                proxyOutbound,
                mapOf("tag" to "direct", "protocol" to "freedom"),
                mapOf("tag" to "block", "protocol" to "blackhole")
            ),
            "routing" to mapOf(
                "domainStrategy" to "AsIs",
                "rules" to listOf(
                    mapOf(
                        "type" to "field",
                        "ip" to listOf(
                            "10.0.0.0/8",
                            "172.16.0.0/12",
                            "192.168.0.0/16",
                            "127.0.0.0/8",
                            "fc00::/7",
                            "fe80::/10"
                        ),
                        "outboundTag" to if (settings.bypassLan) "direct" else "proxy"
                    )
                )
            )
        )

        return gson.toJson(root)
    }

    fun buildTun2SocksYaml(
        mtu: Int,
        socksPort: Int = 10808
    ): String {
        return """
            tunnel:
              mtu: $mtu
              ipv4: 10.89.0.2
              ipv6: 'fd00:zeno::2'
            socks5:
              port: $socksPort
              address: 127.0.0.1
              udp: 'udp'
            misc:
              task-stack-size: 24576
              tcp-buffer-size: 65536
              connect-timeout: 5000
              read-write-timeout: 60000
              log-file: stderr
              log-level: warn
              limit-nofile: 65535
        """.trimIndent()
    }

    private fun buildGamingMux(settings: AppSettings, hasVisionFlow: Boolean): Map<String, Any>? {
        if (!settings.gamingLowPing || hasVisionFlow) return null
        return mapOf(
            "enabled" to true,
            "concurrency" to -1,
            "xudpConcurrency" to 16,
            "xudpProxyUDP443" to "reject"
        )
    }

    private fun buildVlessOutbound(server: ServerProfile, settings: AppSettings): Map<String, Any> {
        val uri = URI(server.rawUri)
        val uuid = (uri.userInfo ?: "").trim()
        val params = parseQuery(uri.rawQuery)
        val userMap = linkedMapOf<String, Any>(
            "id" to uuid,
            "encryption" to (params["encryption"]?.ifBlank { "none" } ?: "none")
        )
        val flow = params["flow"]?.trim()
        val net = server.network.lowercase()
        val attachFlow = !flow.isNullOrBlank() && (net == "tcp" || net == "raw" || net.isBlank())
        if (attachFlow) {
            userMap["flow"] = flow!!
        }

        val out = linkedMapOf<String, Any>(
            "tag" to "proxy",
            "protocol" to "vless",
            "settings" to mapOf(
                "vnext" to listOf(
                    mapOf(
                        "address" to server.address,
                        "port" to server.port,
                        "users" to listOf(userMap)
                    )
                )
            ),
            "streamSettings" to buildXrayStreamSettings(server, params)
        )
        val mux = buildGamingMux(settings, attachFlow)
        if (mux != null) out["mux"] = mux
        return out
    }

    private fun buildTrojanOutbound(server: ServerProfile, settings: AppSettings): Map<String, Any> {
        val uri = URI(server.rawUri)
        val password = (uri.userInfo ?: "").trim()
        val params = parseQuery(uri.rawQuery)
        val effectiveServer = if (server.security.isBlank() || server.security == "none") {
            server.copy(security = "tls")
        } else {
            server
        }

        val out = linkedMapOf<String, Any>(
            "tag" to "proxy",
            "protocol" to "trojan",
            "settings" to mapOf(
                "servers" to listOf(
                    mapOf(
                        "address" to server.address,
                        "port" to server.port,
                        "password" to password
                    )
                )
            ),
            "streamSettings" to buildXrayStreamSettings(effectiveServer, params)
        )
        val mux = buildGamingMux(settings, false)
        if (mux != null) out["mux"] = mux
        return out
    }

    private fun buildVmessOutbound(server: ServerProfile, settings: AppSettings): Map<String, Any> {
        val payload = server.rawUri.removePrefix("vmess://").substringBefore("#").trim()
        val decoded = String(Base64.decode(payload, Base64.DEFAULT), StandardCharsets.UTF_8)
        val obj = JsonParser.parseString(decoded).asJsonObject
        val uuid = obj.get("id")?.asString ?: ""
        val alterId = obj.get("aid")?.asInt ?: 0
        val security = obj.get("scy")?.asString ?: "auto"
        val path = obj.get("path")?.asString ?: "/"
        val host = obj.get("host")?.asString ?: ""

        val params = mutableMapOf<String, String>()
        if (path.isNotBlank()) params["path"] = path
        if (host.isNotBlank()) params["host"] = host

        val out = linkedMapOf<String, Any>(
            "tag" to "proxy",
            "protocol" to "vmess",
            "settings" to mapOf(
                "vnext" to listOf(
                    mapOf(
                        "address" to server.address,
                        "port" to server.port,
                        "users" to listOf(
                            mapOf(
                                "id" to uuid,
                                "alterId" to alterId,
                                "security" to security
                            )
                        )
                    )
                )
            ),
            "streamSettings" to buildXrayStreamSettings(server, params)
        )
        val mux = buildGamingMux(settings, false)
        if (mux != null) out["mux"] = mux
        return out
    }

    private fun buildShadowsocksOutbound(server: ServerProfile): Map<String, Any> {
        val withoutScheme = server.rawUri.removePrefix("ss://").substringBefore("#").substringBefore("?")
        val userInfo = if (withoutScheme.contains("@")) {
            val rawUser = withoutScheme.substringBefore("@")
            if (rawUser.contains(":")) rawUser
            else String(Base64.decode(rawUser, Base64.URL_SAFE or Base64.NO_WRAP), StandardCharsets.UTF_8)
        } else {
            String(Base64.decode(withoutScheme, Base64.DEFAULT), StandardCharsets.UTF_8).substringBefore("@")
        }
        val method = userInfo.substringBefore(":", "aes-256-gcm")
        val password = userInfo.substringAfter(":", "")

        return linkedMapOf(
            "tag" to "proxy",
            "protocol" to "shadowsocks",
            "settings" to mapOf(
                "servers" to listOf(
                    mapOf(
                        "address" to server.address,
                        "port" to server.port,
                        "method" to method,
                        "password" to password
                    )
                )
            ),
            "streamSettings" to mapOf(
                "sockopt" to mapOf("tcpNoDelay" to true)
            )
        )
    }

    private fun buildWireGuardOutbound(server: ServerProfile): Map<String, Any> {
        var privateKey = ""
        var publicKey = ""
        var address = "10.0.0.2/32"
        for (line in server.rawUri.lineSequence()) {
            val clean = line.trim()
            if (clean.startsWith("PrivateKey", ignoreCase = true)) privateKey = clean.substringAfter("=").trim()
            if (clean.startsWith("PublicKey", ignoreCase = true)) publicKey = clean.substringAfter("=").trim()
            if (clean.startsWith("Address", ignoreCase = true)) address = clean.substringAfter("=").trim()
        }
        return linkedMapOf(
            "tag" to "proxy",
            "protocol" to "wireguard",
            "settings" to mapOf(
                "secretKey" to privateKey,
                "address" to listOf(address),
                "peers" to listOf(
                    mapOf(
                        "publicKey" to publicKey,
                        "endpoint" to "${server.address}:${server.port}"
                    )
                )
            )
        )
    }

    private fun buildXrayStreamSettings(
        server: ServerProfile,
        params: Map<String, String>
    ): Map<String, Any> {
        val net = server.network.lowercase().ifBlank { "tcp" }
        val sec = server.security.lowercase().ifBlank { "none" }
        val sni = server.sni.ifBlank { params["host"] ?: server.address }

        val stream = linkedMapOf<String, Any>(
            "network" to net,
            "security" to sec,
            "sockopt" to mapOf(
                "tcpNoDelay" to true
            )
        )

        if (sec == "tls") {
            val tlsSettings = linkedMapOf<String, Any>(
                "serverName" to sni,
                "allowInsecure" to (params["allowinsecure"] == "1" || params["insecure"] == "1")
            )
            val alpn = params["alpn"]
            if (!alpn.isNullOrBlank()) {
                val list = alpn.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                if (list.isNotEmpty()) tlsSettings["alpn"] = list
            }
            val fp = params["fp"]?.trim()
            if (!fp.isNullOrBlank()) tlsSettings["fingerprint"] = fp
            stream["tlsSettings"] = tlsSettings
        } else if (sec == "reality") {
            stream["realitySettings"] = linkedMapOf(
                "serverName" to sni,
                "fingerprint" to (params["fp"]?.ifBlank { "chrome" } ?: "chrome"),
                "publicKey" to (params["pbk"] ?: ""),
                "shortId" to (params["sid"] ?: ""),
                "spiderX" to (params["spx"] ?: "/")
            )
        }

        when (net) {
            "xhttp", "splithttp" -> {
                val xhttp = linkedMapOf<String, Any>(
                    "path" to (params["path"]?.ifBlank { "/" } ?: "/"),
                    "mode" to (params["mode"]?.ifBlank { "auto" } ?: "auto")
                )
                val host = (params["host"] ?: server.sni).trim()
                if (host.isNotBlank()) xhttp["host"] = host
                val extraRaw = params["extra"]?.trim()
                if (!extraRaw.isNullOrBlank()) {
                    try {
                        xhttp["extra"] = JsonParser.parseString(extraRaw)
                    } catch (_: Exception) {
                    }
                }
                stream["xhttpSettings"] = xhttp
            }
            "ws" -> {
                val ws = linkedMapOf<String, Any>(
                    "path" to (params["path"]?.ifBlank { "/" } ?: "/")
                )
                val host = (params["host"] ?: server.sni).trim()
                if (host.isNotBlank()) ws["headers"] = mapOf("Host" to host)
                stream["wsSettings"] = ws
            }
            "grpc" -> {
                stream["grpcSettings"] = linkedMapOf(
                    "serviceName" to (params["servicename"] ?: ""),
                    "multiMode" to (params["mode"] == "multi")
                )
            }
        }

        return stream
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else URLDecoder.decode(pair.substring(0, idx), "UTF-8").lowercase() to
                URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
        }.toMap()
    }
}
