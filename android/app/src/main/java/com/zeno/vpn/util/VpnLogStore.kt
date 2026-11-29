package com.zeno.vpn.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class VpnLogEntry(
    val timestamp: String,
    val level: String,
    val tag: String,
    val message: String
)

object VpnLogStore {
    private const val MAX_ENTRIES = 250
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _logs = MutableStateFlow<List<VpnLogEntry>>(emptyList())
    val logs: StateFlow<List<VpnLogEntry>> = _logs.asStateFlow()

    fun info(tag: String, message: String) = append("INFO", tag, message)
    fun warn(tag: String, message: String) = append("WARN", tag, message)
    fun error(tag: String, message: String) = append("ERROR", tag, message)

    private fun append(level: String, tag: String, message: String) {
        val clean = message.trim()
        if (clean.isEmpty()) return
        val entry = VpnLogEntry(
            timestamp = timeFormat.format(Date()),
            level = level,
            tag = tag,
            message = clean
        )
        _logs.update { current ->
            (current + entry).takeLast(MAX_ENTRIES)
        }
    }

    fun clear() {
        _logs.value = emptyList()
    }

    fun exportText(): String =
        _logs.value.joinToString("\n") { "[${it.timestamp}] [${it.level}] [${it.tag}] ${it.message}" }
}
