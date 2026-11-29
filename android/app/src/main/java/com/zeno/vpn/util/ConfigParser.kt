package com.zeno.vpn.util

import android.util.Base64
import com.google.gson.JsonParser
import com.zeno.vpn.data.model.ServerProfile
import com.zeno.vpn.data.model.VpnProtocol
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object ConfigParser {

    data class ParseResult(
        val profiles: List<ServerProfile>,
        val errors: List<String>
    )

    fun parseBatch(rawInput: String, subscriptionId: String? = null): ParseResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return ParseResult(emptyList(), listOf("Input is empty."))
        }

        // Check if the payload is a standard WireGuard INI .conf file
        if (trimmed.contains("[Interface]", ignoreCase = true) && trimmed.contains("[Peer]", ignoreCase = true)) {
            val wg = parseWireGuardConf(trimmed, subscriptionId)
            return if (wg != null) {
                ParseResult(listOf(wg), emptyList())
            } else {
                ParseResult(emptyList(), listOf("Invalid WireGuard .conf format: missing valid Endpoint."))
            }
        }

        // Decode Base64 subscription body if it does not directly contain protocol schemes
        val expandedText = if (!containsKnownScheme(trimmed)) {
            decodeBase64Safe(trimmed) ?: trimmed
        } else {
            trimmed
        }

        val lines = expandedText
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
            .toList()

        val profiles = mutableListOf<ServerProfile>()
        val errors = mutableListOf<String>()

        for ((index, line) in lines.withIndex()) {
            try {
                val parsed = parseSingleUri(line, subscriptionId)
                if (parsed != null) {
                    profiles.add(parsed)
                } else {
                    errors.add("Line ${index + 1}: Unsupported or malformed URI.")
                }
            } catch (e: Exception) {
                errors.add("Line ${index + 1}: ${e.message ?: "Parse error"}")
            }
        }

        return ParseResult(profiles, errors)
    }

    private fun containsKnownScheme(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("vless://") ||
            lower.contains("vmess://") ||
            lower.contains("trojan://") ||
            lower.contains("ss://") ||
            lower.contains("wg://") ||
            lower.contains("wireguard://")
    }

    private fun parseSingleUri(uriString: String, subscriptionId: String?): ServerProfile? {
        val scheme = uriString.substringBefore("://", "").lowercase()
        return when (scheme) {
            "vless" -> parseVlessOrTrojan(uriString, VpnProtocol.VLESS, subscriptionId)
            "trojan" -> parseVlessOrTrojan(uriString, VpnProtocol.TROJAN, subscriptionId)
            "vmess" -> parseVmess(uriString, subscriptionId)
            "ss" -> parseShadowsocks(uriString, subscriptionId)
            "wg", "wireguard" -> parseWireGuardUri(uriString, subscriptionId)
            else -> null
        }
    }

    private fun parseVlessOrTrojan(
        rawUri: String,
        protocol: VpnProtocol,
        subscriptionId: String?
    ): ServerProfile? {
        val uri = URI(rawUri)
        val host = uri.host ?: return null
        val port = if (uri.port in 1..65535) uri.port else 443
        val queryParams = parseQuery(uri.rawQuery)
        val remark = uri.rawFragment?.let { urlDecode(it) }?.takeIf { it.isNotBlank() }
            ?: "${protocol.displayName} ($host)"

        val network = queryParams["type"] ?: queryParams["net"] ?: "tcp"
        val defaultSecurity = if (protocol == VpnProtocol.TROJAN) "tls" else "none"
        val security = queryParams["security"] ?: defaultSecurity
        val sni = queryParams["sni"] ?: queryParams["peer"] ?: ""

        return ServerProfile(
            name = remark,
            protocol = protocol,
            address = host,
            port = port,
            network = network,
            security = security,
            sni = sni,
            rawUri = rawUri,
            subscriptionId = subscriptionId
        )
    }

    private fun parseVmess(rawUri: String, subscriptionId: String?): ServerProfile? {
        val payload = rawUri.removePrefix("vmess://").substringBefore("#").trim()
        val decodedJson = decodeBase64Safe(payload) ?: return null
        val obj = JsonParser.parseString(decodedJson).asJsonObject

        val host = obj.get("add")?.asString?.takeIf { it.isNotBlank() } ?: return null
        val port = obj.get("port")?.asString?.toIntOrNull()
            ?: obj.get("port")?.asInt
            ?: 443
        val remark = obj.get("ps")?.asString?.takeIf { it.isNotBlank() } ?: "VMess ($host)"
        val network = obj.get("net")?.asString?.takeIf { it.isNotBlank() } ?: "tcp"
        val tls = obj.get("tls")?.asString?.takeIf { it.isNotBlank() } ?: "none"
        val sni = obj.get("sni")?.asString ?: obj.get("host")?.asString ?: ""

        return ServerProfile(
            name = remark,
            protocol = VpnProtocol.VMESS,
            address = host,
            port = port,
            network = network,
            security = tls,
            sni = sni,
            rawUri = rawUri,
            subscriptionId = subscriptionId
        )
    }

    private fun parseShadowsocks(rawUri: String, subscriptionId: String?): ServerProfile? {
        val withoutScheme = rawUri.removePrefix("ss://")
        val remarkPart = withoutScheme.substringAfter("#", "")
        val remark = if (remarkPart.isNotBlank()) urlDecode(remarkPart) else null
        val mainPart = withoutScheme.substringBefore("#").substringBefore("?")

        val hostPortPart = if (mainPart.contains("@")) {
            mainPart.substringAfter("@")
        } else {
            val decoded = decodeBase64Safe(mainPart) ?: return null
            decoded.substringAfter("@", "")
        }

        val host = hostPortPart.substringBeforeLast(":", "").trim('[', ']')
        val port = hostPortPart.substringAfterLast(":", "").toIntOrNull() ?: return null
        if (host.isBlank() || port !in 1..65535) return null

        return ServerProfile(
            name = remark ?: "Shadowsocks ($host)",
            protocol = VpnProtocol.SHADOWSOCKS,
            address = host,
            port = port,
            network = "tcp",
            security = "aead",
            sni = "",
            rawUri = rawUri,
            subscriptionId = subscriptionId
        )
    }

    private fun parseWireGuardUri(rawUri: String, subscriptionId: String?): ServerProfile? {
        val normalized = rawUri.replaceFirst("wireguard://", "wg://")
        val uri = URI(normalized)
        val host = uri.host ?: return null
        val port = if (uri.port in 1..65535) uri.port else 51820
        val remark = uri.rawFragment?.let { urlDecode(it) }?.takeIf { it.isNotBlank() }
            ?: "WireGuard ($host)"

        return ServerProfile(
            name = remark,
            protocol = VpnProtocol.WIREGUARD,
            address = host,
            port = port,
            network = "udp",
            security = "noise-ik",
            sni = "",
            rawUri = rawUri,
            subscriptionId = subscriptionId
        )
    }

    private fun parseWireGuardConf(confText: String, subscriptionId: String?): ServerProfile? {
        var endpointLine: String? = null
        for (line in confText.lineSequence()) {
            val clean = line.trim()
            if (clean.startsWith("Endpoint", ignoreCase = true) && clean.contains("=")) {
                endpointLine = clean.substringAfter("=").trim()
                break
            }
        }
        val ep = endpointLine ?: return null
        val host = ep.substringBeforeLast(":").trim('[', ']')
        val port = ep.substringAfterLast(":").toIntOrNull() ?: return null
        if (host.isBlank() || port !in 1..65535) return null

        return ServerProfile(
            name = "WireGuard ($host)",
            protocol = VpnProtocol.WIREGUARD,
            address = host,
            port = port,
            network = "udp",
            security = "noise-ik",
            sni = "",
            rawUri = confText,
            subscriptionId = subscriptionId
        )
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split("&")
            .mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null
                else urlDecode(pair.substring(0, idx)).lowercase() to urlDecode(pair.substring(idx + 1))
            }
            .toMap()
    }

    private fun urlDecode(value: String): String =
        try {
            URLDecoder.decode(value, StandardCharsets.UTF_8.name())
        } catch (_: Exception) {
            value
        }

    fun decodeBase64Safe(input: String): String? {
        val cleaned = input.replace("\\s".toRegex(), "")
        val padded = when (cleaned.length % 4) {
            2 -> "$cleaned=="
            3 -> "$cleaned="
            else -> cleaned
        }
        return try {
            String(Base64.decode(padded, Base64.URL_SAFE or Base64.NO_WRAP), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            try {
                String(Base64.decode(padded, Base64.DEFAULT), StandardCharsets.UTF_8)
            } catch (_: Exception) {
                null
            }
        }
    }
}
