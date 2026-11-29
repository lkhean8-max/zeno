package com.zeno.vpn.vpn

import com.zeno.vpn.data.model.ConnectionStatus
import com.zeno.vpn.data.model.VpnTrafficStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class VpnRuntimeSnapshot(
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val activeServerId: String? = null,
    val connectedSinceElapsedMs: Long = 0L,
    val durationSeconds: Long = 0L,
    val trafficStats: VpnTrafficStats = VpnTrafficStats(),
    val lastError: String? = null
)

object VpnRuntimeState {
    private val _snapshot = MutableStateFlow(VpnRuntimeSnapshot())
    val snapshot: StateFlow<VpnRuntimeSnapshot> = _snapshot.asStateFlow()

    fun setConnecting(serverId: String) {
        _snapshot.value = VpnRuntimeSnapshot(
            status = ConnectionStatus.CONNECTING,
            activeServerId = serverId,
            connectedSinceElapsedMs = 0L,
            durationSeconds = 0L,
            trafficStats = VpnTrafficStats(),
            lastError = null
        )
    }

    fun setConnected(serverId: String, startedAtElapsedMs: Long) {
        _snapshot.update {
            it.copy(
                status = ConnectionStatus.CONNECTED,
                activeServerId = serverId,
                connectedSinceElapsedMs = startedAtElapsedMs,
                durationSeconds = 0L,
                lastError = null
            )
        }
    }

    fun updateTelemetry(durationSeconds: Long, stats: VpnTrafficStats) {
        _snapshot.update {
            if (it.status == ConnectionStatus.CONNECTED) {
                it.copy(durationSeconds = durationSeconds, trafficStats = stats)
            } else {
                it
            }
        }
    }

    fun setDisconnecting() {
        _snapshot.update { it.copy(status = ConnectionStatus.DISCONNECTING) }
    }

    fun setDisconnected(error: String? = null) {
        _snapshot.value = VpnRuntimeSnapshot(
            status = if (error != null) ConnectionStatus.ERROR else ConnectionStatus.DISCONNECTED,
            activeServerId = null,
            connectedSinceElapsedMs = 0L,
            durationSeconds = 0L,
            trafficStats = VpnTrafficStats(),
            lastError = error
        )
    }

    fun clearError() {
        _snapshot.update {
            if (it.status == ConnectionStatus.ERROR) {
                it.copy(status = ConnectionStatus.DISCONNECTED, lastError = null)
            } else {
                it.copy(lastError = null)
            }
        }
    }
}
