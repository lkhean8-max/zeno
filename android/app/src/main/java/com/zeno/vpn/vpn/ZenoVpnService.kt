package com.zeno.vpn.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.zeno.vpn.MainActivity
import com.zeno.vpn.data.local.ZenoStorage
import com.zeno.vpn.data.model.AppSettings
import com.zeno.vpn.data.model.ConnectionStatus
import com.zeno.vpn.data.model.ServerProfile
import com.zeno.vpn.data.model.VpnTrafficStats
import com.zeno.vpn.util.LatencyTester
import com.zeno.vpn.util.RootHotspotManager
import com.zeno.vpn.util.VpnLogStore
import hev.htproxy.TProxyService
import kotlinx.coroutines.*
import java.io.File
import java.net.ServerSocket

class ZenoVpnService : VpnService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tunInterface: ParcelFileDescriptor? = null
    private var xrayProcess: Process? = null
    private var logReaderJob: Job? = null
    private var tProxyRunning = false
    private var rootShareActive = false
    private var telemetryJob: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                VpnLogStore.info("VPN", "Disconnect requested by user.")
                stopTunnel(error = null)
                return START_NOT_STICKY
            }
            ACTION_CONNECT -> {
                val serverId = intent.getStringExtra(EXTRA_SERVER_ID)
                if (serverId.isNullOrBlank()) {
                    val msg = "No server ID provided to VPN service."
                    VpnLogStore.error("VPN", msg)
                    VpnRuntimeState.setDisconnected(msg)
                    stopSelf()
                    return START_NOT_STICKY
                }
                startTunnel(serverId)
                return START_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    private fun allocateFreeLocalPort(): Int {
        return try {
            ServerSocket(0).use { it.localPort }
        } catch (_: Exception) {
            10808
        }
    }

    private fun startTunnel(serverId: String) {
        val storage = ZenoStorage(applicationContext)
        val server = storage.getServers().find { it.id == serverId }
        if (server == null) {
            val msg = "Selected server configuration not found."
            VpnLogStore.error("VPN", msg)
            VpnRuntimeState.setDisconnected(msg)
            stopSelf()
            return
        }
        val settings = storage.getSettings()

        VpnLogStore.info("VPN", "Connecting to '${server.name}' (${server.protocol.displayName} ${server.address}:${server.port}, net=${server.network}, gaming=${settings.gamingLowPing})")
        VpnRuntimeState.setConnecting(server.id)
        promoteToForeground("Connecting to ${server.name}...")

        serviceScope.launch {
            try {
                // 1. Verify upstream server reachability
                val handshakeMs = LatencyTester.measureTcpLatency(server.address, server.port, timeoutMs = 4000)
                if (handshakeMs == null && !server.network.equals("udp", ignoreCase = true)) {
                    val err = "Server unreachable: ${server.address}:${server.port} timed out."
                    VpnLogStore.error("NET", err)
                    stopTunnel(err)
                    return@launch
                }
                VpnLogStore.info("NET", "Upstream endpoint handshake OK (${handshakeMs ?: 0}ms)")

                // 2. Locate bundled Xray-core ARM64 binary
                val nativeDir = applicationInfo.nativeLibraryDir
                val xrayBin = File(nativeDir, "libxray.so")
                if (!xrayBin.exists() || !xrayBin.canExecute()) {
                    val err = "Xray core binary missing in nativeLibraryDir ($nativeDir)."
                    VpnLogStore.error("CORE", err)
                    stopTunnel(err)
                    return@launch
                }

                // 3. Establish Android TUN interface
                val pfd = buildTunInterface(server, settings)
                if (pfd == null) {
                    val err = "Android OS denied or failed to create TUN interface."
                    VpnLogStore.error("TUN", err)
                    stopTunnel(err)
                    return@launch
                }
                tunInterface = pfd
                VpnLogStore.info("TUN", "Established tun0 (fd=${pfd.fd}, mtu=${settings.mtu})")

                // 4. Write private Xray JSON config inside sandbox filesDir
                val socksPort = allocateFreeLocalPort()
                val xrayConfigFile = File(filesDir, "zeno_xray_runtime.json")
                val xrayJson = CoreConfigBuilder.buildXrayConfigJson(server, settings, socksPort)
                xrayConfigFile.writeText(xrayJson, Charsets.UTF_8)

                // 5. Start Xray-core local SOCKS5 proxy and stream stdout/stderr to VpnLogStore
                val pb = ProcessBuilder(
                    xrayBin.absolutePath,
                    "run",
                    "-c",
                    xrayConfigFile.absolutePath
                )
                pb.directory(filesDir)
                pb.environment()["XRAY_LOCATION_ASSET"] = filesDir.absolutePath
                pb.environment()["XRAY_LOCATION_CONFIG"] = filesDir.absolutePath
                pb.redirectErrorStream(true)

                val xrayProc = pb.start()
                xrayProcess = xrayProc

                val recentOutput = mutableListOf<String>()
                logReaderJob = serviceScope.launch {
                    try {
                        xrayProc.inputStream.bufferedReader().useLines { lines ->
                            lines.forEach { line ->
                                val trimmed = line.trim()
                                if (trimmed.isNotEmpty()) {
                                    synchronized(recentOutput) {
                                        recentOutput.add(trimmed)
                                        if (recentOutput.size > 20) recentOutput.removeAt(0)
                                    }
                                    if (!trimmed.startsWith("Xray ") && !trimmed.startsWith("A unified platform")) {
                                        VpnLogStore.info("XRAY", trimmed)
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {
                    }
                }

                delay(500L)
                if (!xrayProc.isAlive) {
                    val code = xrayProc.exitValue()
                    val tail = synchronized(recentOutput) {
                        recentOutput.filterNot {
                            it.startsWith("Xray ") ||
                                it.startsWith("A unified platform") ||
                                it.contains("Reading config:")
                        }.takeLast(4).joinToString("\n")
                    }.ifBlank { "Exit $code" }
                    VpnLogStore.error("XRAY", "Core exited with code $code: $tail")
                    stopTunnel("Xray error ($code): $tail")
                    return@launch
                }
                VpnLogStore.info("XRAY", "Core running on 127.0.0.1:$socksPort")

                // 6. Start JNI hev-socks5-tunnel bound directly to Android's TUN file descriptor
                val t2sConfigFile = File(filesDir, "zeno_t2s_runtime.yml")
                t2sConfigFile.writeText(
                    CoreConfigBuilder.buildTun2SocksYaml(settings.mtu, socksPort),
                    Charsets.UTF_8
                )
                TProxyService.TProxyStartService(t2sConfigFile.absolutePath, pfd.fd)
                tProxyRunning = true
                VpnLogStore.info("TUN", "hev-socks5-tunnel active on fd=${pfd.fd}")

                // 7. Apply rooted hotspot tethering rules if enabled
                if (settings.rootHotspotShare) {
                    val rootRes = RootHotspotManager.enableHotspotVpnShare("tun0")
                    rootShareActive = rootRes.success
                }

                val startedAt = SystemClock.elapsedRealtime()
                VpnRuntimeState.setConnected(server.id, startedAt)
                promoteToForeground("Connected • ${server.name}")
                VpnLogStore.info("VPN", "Tunnel PROTECTED and routing traffic.")
                startTelemetryLoop(startedAt)

                val exitCode = xrayProc.waitFor()
                if (VpnRuntimeState.snapshot.value.status == ConnectionStatus.CONNECTED) {
                    val msg = "Xray tunnel terminated unexpectedly (exit code $exitCode)."
                    VpnLogStore.error("XRAY", msg)
                    stopTunnel(msg)
                }
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                val msg = "VPN Engine Error: ${e.message ?: "Unknown failure"}"
                VpnLogStore.error("VPN", msg)
                stopTunnel(msg)
            }
        }
    }

    private fun buildTunInterface(server: ServerProfile, settings: AppSettings): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession("ZENO VPN - ${server.name}")
            .setMtu(settings.mtu)
            .addAddress("10.89.0.2", 30)
            .addDnsServer(settings.dnsPrimary)
            .addDnsServer(settings.dnsSecondary)
            .addDisallowedApplication(packageName)

        if (settings.enableIpv6) {
            builder.addAddress("fd00:zeno::2", 126)
            builder.addRoute("::", 0)
        }

        if (settings.bypassLan) {
            builder.addRoute("1.0.0.0", 8)
            builder.addRoute("2.0.0.0", 7)
            builder.addRoute("4.0.0.0", 6)
            builder.addRoute("8.0.0.0", 7)
            builder.addRoute("11.0.0.0", 8)
            builder.addRoute("12.0.0.0", 6)
            builder.addRoute("16.0.0.0", 4)
            builder.addRoute("32.0.0.0", 3)
            builder.addRoute("64.0.0.0", 2)
            builder.addRoute("128.0.0.0", 3)
            builder.addRoute("160.0.0.0", 5)
            builder.addRoute("168.0.0.0", 6)
            builder.addRoute("172.0.0.0", 12)
            builder.addRoute("172.32.0.0", 11)
            builder.addRoute("172.64.0.0", 10)
            builder.addRoute("172.128.0.0", 9)
            builder.addRoute("173.0.0.0", 8)
            builder.addRoute("174.0.0.0", 7)
            builder.addRoute("176.0.0.0", 4)
            builder.addRoute("192.0.0.0", 9)
            builder.addRoute("192.128.0.0", 11)
            builder.addRoute("192.160.0.0", 13)
            builder.addRoute("192.169.0.0", 16)
            builder.addRoute("192.170.0.0", 15)
            builder.addRoute("192.172.0.0", 14)
            builder.addRoute("192.176.0.0", 12)
            builder.addRoute("192.192.0.0", 10)
            builder.addRoute("193.0.0.0", 8)
            builder.addRoute("194.0.0.0", 7)
            builder.addRoute("196.0.0.0", 6)
            builder.addRoute("200.0.0.0", 5)
            builder.addRoute("208.0.0.0", 4)
        } else {
            builder.addRoute("0.0.0.0", 0)
        }

        return builder.establish()
    }

    private fun startTelemetryLoop(startedAtElapsedMs: Long) {
        telemetryJob?.cancel()
        telemetryJob = serviceScope.launch {
            var prevRx = 0L
            var prevTx = 0L

            while (isActive) {
                delay(1000L)
                val statsArr = try {
                    TProxyService.TProxyGetStats()
                } catch (_: Exception) {
                    null
                }

                val totalUp = if (statsArr != null && statsArr.size >= 4) statsArr[1].coerceAtLeast(0L) else 0L
                val totalDown = if (statsArr != null && statsArr.size >= 4) statsArr[3].coerceAtLeast(0L) else 0L

                val downSpeed = (totalDown - prevRx).coerceAtLeast(0L)
                val upSpeed = (totalUp - prevTx).coerceAtLeast(0L)

                prevRx = totalDown
                prevTx = totalUp

                val durationSec = ((SystemClock.elapsedRealtime() - startedAtElapsedMs) / 1000L).coerceAtLeast(0L)
                VpnRuntimeState.updateTelemetry(
                    durationSeconds = durationSec,
                    stats = VpnTrafficStats(
                        downloadBytes = totalDown,
                        uploadBytes = totalUp,
                        downloadSpeedBytesPerSec = downSpeed,
                        uploadSpeedBytesPerSec = upSpeed
                    )
                )
            }
        }
    }

    private fun stopTunnel(error: String?) {
        VpnRuntimeState.setDisconnecting()
        telemetryJob?.cancel()
        telemetryJob = null

        if (rootShareActive) {
            rootShareActive = false
            CoroutineScope(Dispatchers.IO).launch {
                RootHotspotManager.disableHotspotVpnShare("tun0")
            }
        }

        if (tProxyRunning) {
            try { TProxyService.TProxyStopService() } catch (_: Exception) {}
            tProxyRunning = false
        }

        logReaderJob?.cancel()
        logReaderJob = null

        try { xrayProcess?.destroy() } catch (_: Exception) {}
        xrayProcess = null

        try { tunInterface?.close() } catch (_: Exception) {}
        tunInterface = null

        try {
            File(filesDir, "zeno_xray_runtime.json").delete()
            File(filesDir, "zeno_t2s_runtime.yml").delete()
        } catch (_: Exception) {}

        VpnRuntimeState.setDisconnected(error)
        VpnLogStore.info("VPN", if (error == null) "Tunnel disconnected cleanly." else "Tunnel stopped with error.")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun promoteToForeground(statusText: String) {
        val channelId = "zeno_vpn_tunnel"
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "ZENO VPN Tunnel",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val disconnectIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ZenoVpnService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notification = builder
            .setContentTitle("ZENO VPN")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(openAppIntent)
            .addAction(
                Notification.Action.Builder(
                    null,
                    "Disconnect",
                    disconnectIntent
                ).build()
            )
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onRevoke() {
        VpnLogStore.warn("VPN", "VPN permission revoked by system or another VPN app.")
        stopTunnel("VPN permission was revoked by the system or another VPN app.")
        super.onRevoke()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CONNECT = "com.zeno.vpn.ACTION_CONNECT"
        const val ACTION_DISCONNECT = "com.zeno.vpn.ACTION_DISCONNECT"
        const val EXTRA_SERVER_ID = "extra_server_id"
        private const val NOTIFICATION_ID = 1001
    }
}
