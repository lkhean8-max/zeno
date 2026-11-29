package com.zeno.vpn.util

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

object LatencyTester {
    suspend fun measureTcpLatency(host: String, port: Int, timeoutMs: Int = 3000): Int? =
        withContext(Dispatchers.IO) {
            if (host.isBlank() || port !in 1..65535) return@withContext null
            val socket = Socket()
            try {
                val start = SystemClock.elapsedRealtime()
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                val elapsed = (SystemClock.elapsedRealtime() - start).toInt()
                elapsed.coerceAtLeast(1)
            } catch (_: Exception) {
                null
            } finally {
                try {
                    socket.close()
                } catch (_: Exception) {
                }
            }
        }
}
