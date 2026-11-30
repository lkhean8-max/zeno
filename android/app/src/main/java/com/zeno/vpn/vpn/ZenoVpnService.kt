package com.zeno.vpn.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.zeno.vpn.MainActivity
import com.zeno.vpn.R
import com.zeno.vpn.data.local.ZenoStorage
import com.zeno.vpn.data.model.AppSettings
import com.zeno.vpn.data.model.ConnectionStatus
import com.zeno.vpn.data.model.ServerProfile
import com.zeno.vpn.data.model.VpnTrafficStats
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
    private var connectionJob: Job? = null
    private var activeServerId: String? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastReconnectAtMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        registerNetworkMonitor()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                VpnLogStore.info("VPN", "Disconnect requested by user.")
                activeServerId = null
                connectionJob?.cancel()
                serviceScope.launch {
                    teardownTunnelResources()
                    VpnRuntimeState.setDisconnected(null)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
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
                switchOrStartTunnel(serverId)
                return START_STICKY
            }
            ACTION_NEXT_SERVER -> {
                val storage = ZenoStorage(applicationContext)
                val servers = storage.getServers()
                if (servers.isEmpty()) {
                    VpnLogStore.warn("VPN", "No servers available to switch from notification bar.")
                    return START_NOT_STICKY
                }
                val currentId = activeServerId ?: storage.getSelectedServerId()
                val idx = servers.indexOfFirst { it.id == currentId }
                val nextServer = servers[(idx + 1) % servers.size]
                storage.saveSelectedServerId(nextServer.id)
                VpnLogStore.info("VPN", "Switching server from notification bar -> ${nextServer.name}")
                switchOrStartTunnel(nextServer.id)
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

    private fun switchOrStartTunnel(serverId: String) {
        activeServerId = serverId
        connectionJob?.cancel()
        connectionJob = serviceScope.launch {
            val wasRunning = tunInterface != null || xrayProcess != null || tProxyRunning ||
                VpnRuntimeState.snapshot.value.status == ConnectionStatus.CONNECTED ||
                VpnRuntimeState.snapshot.value.status == ConnectionStatus.CONNECTING

            if (wasRunning) {
                VpnLogStore.info("VPN", "Disconnecting current tunnel cleanly before reconnecting...")
                VpnRuntimeState.setDisconnecting()
                teardownTunnelResources()
                delay(450L)
            }

            if (!isActive) return@launch
            runTunnelConnect(serverId)
        }
    }

    private suspend fun teardownTunnelResources() {
        telemetryJob?.cancel()
        telemetryJob = null
        logReaderJob?.cancel()
        logReaderJob = null

        if (rootShareActive) {
            runCatching { RootHotspotManager.disableHotspotVpnShare("tun0") }
            rootShareActive = false
        }

        if (tProxyRunning) {
            runCatching { TProxyService.TProxyStopService() }
            tProxyRunning = false
        }

        xrayProcess?.let { proc ->
            runCatching {
                proc.destroy()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && proc.isAlive) {
                    proc.destroyForcibly()
                }
            }
        }
        xrayProcess = null

        tunInterface?.let { pfd ->
            runCatching { pfd.close() }
        }
        tunInterface = null
    }

    private suspend fun runTunnelConnect(serverId: String) {
        val storage = ZenoStorage(applicationContext)
        val server = storage.getServers().find { it.id == serverId }
        if (server == null) {
            val msg = "Selected server configuration not found."
            VpnLogStore.error("VPN", msg)
            VpnRuntimeState.setDisconnected(msg)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        val settings = storage.getSettings()
        VpnRuntimeState.setConnecting(server.id)
        postForegroundNotification(server, "Connecting to ${server.name}...")

        val nativeDir = applicationInfo.nativeLibraryDir
        val xrayBin = File(nativeDir, "libxray.so")
        if (!xrayBin.exists() || !xrayBin.canExecute()) {
            val err = "Xray core binary missing in nativeLibraryDir ($nativeDir)."
            VpnLogStore.error("CORE", err)
            stopTunnel(err)
            return
        }

        val pfd = buildTunInterface(server, settings)
        if (pfd == null) {
            val err = "Android OS denied or failed to create TUN interface."
            VpnLogStore.error("TUN", err)
            stopTunnel(err)
            return
        }
        tunInterface = pfd
        VpnLogStore.info("TUN", "Established tun0 (fd=${pfd.fd}, mtu=${settings.mtu})")

        val socksPort = allocateFreeLocalPort()
        val xrayConfigFile = File(filesDir, "zeno_xray_runtime.json")
        val xrayJson = CoreConfigBuilder.buildXrayConfigJson(server, settings, socksPort)
        xrayConfigFile.writeText(xrayJson, Charsets.UTF_8)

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
            return
        }
        VpnLogStore.info("XRAY", "Core running on 127.0.0.1:$socksPort")

        val t2sConfigFile = File(filesDir, "zeno_t2s_runtime.yml")
        t2sConfigFile.writeText(
            CoreConfigBuilder.buildTun2SocksYaml(settings.mtu, socksPort),
            Charsets.UTF_8
        )
        TProxyService.TProxyStartService(t2sConfigFile.absolutePath, pfd.fd)
        tProxyRunning = true

        if (settings.rootHotspotShare) {
            val res = RootHotspotManager.enableHotspotVpnShare("tun0")
            rootShareActive = res.success
            VpnLogStore.info("ROOT", res.message)
        }

        val startedAt = SystemClock.elapsedRealtime()
        VpnRuntimeState.setConnected(server.id, startedAt)
        postForegroundNotification(server, "Connected • ${server.name}")
        startTelemetryLoop(server, startedAt)
    }

    private fun stopTunnel(error: String?) {
        activeServerId = null
        connectionJob?.cancel()
        serviceScope.launch {
            teardownTunnelResources()
            VpnRuntimeState.setDisconnected(error)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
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

    private fun startTelemetryLoop(server: ServerProfile, startedAtElapsedMs: Long) {
        telemetryJob?.cancel()
        telemetryJob = serviceScope.launch {
            var prevRx = 0L
            var prevTx = 0L
            val showSpeed = ZenoStorage(applicationContext).getSettings().enableSpeedDisplay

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

                val elapsedSec = ((SystemClock.elapsedRealtime() - startedAtElapsedMs) / 1000L).coerceAtLeast(0L)
                VpnRuntimeState.updateTelemetry(
                    durationSeconds = elapsedSec,
                    stats = VpnTrafficStats(
                        downloadBytes = totalDown,
                        uploadBytes = totalUp,
                        downloadSpeedBytesPerSec = downSpeed,
                        uploadSpeedBytesPerSec = upSpeed
                    )
                )

                if (showSpeed) {
                    val speedStr = "↓ ${formatRate(downSpeed)}  ↑ ${formatRate(upSpeed)}"
                    postForegroundNotification(server, "${server.name} • $speedStr")
                }
            }
        }
    }

    private fun formatRate(bytesPerSec: Long): String {
        return when {
            bytesPerSec >= 1_048_576L -> String.format("%.1f MB/s", bytesPerSec / 1_048_576.0)
            bytesPerSec >= 1_024L -> String.format("%.0f KB/s", bytesPerSec / 1_024.0)
            else -> "${bytesPerSec} B/s"
        }
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val targetId = activeServerId ?: return
                val settings = ZenoStorage(applicationContext).getSettings()
                if (!settings.autoReconnect) return

                val now = SystemClock.elapsedRealtime()
                if (now - lastReconnectAtMs < 4000L) return

                val status = VpnRuntimeState.snapshot.value.status
                val procDead = xrayProcess?.isAlive == false
                if (status == ConnectionStatus.CONNECTED || status == ConnectionStatus.ERROR || procDead) {
                    lastReconnectAtMs = now
                    VpnLogStore.info("VPN", "Network changed — auto-reconnecting active server...")
                    switchOrStartTunnel(targetId)
                }
            }
        }
        networkCallback = cb
        runCatching { cm.registerNetworkCallback(request, cb) }
    }

    private fun postForegroundNotification(server: ServerProfile?, statusText: String) {
        val channelId = "zeno_vpn_tunnel"
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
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

        val nextServerIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, ZenoVpnService::class.java).setAction(ACTION_NEXT_SERVER),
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

        val title = if (server != null) "ZENO VPN • ${server.protocol.displayName}" else "ZENO VPN"

        val notification = builder
            .setContentTitle(title)
            .setContentText(statusText)
            .setSmallIcon(R.drawable.zeno_logo)
            .setContentIntent(openAppIntent)
            .addAction(
                Notification.Action.Builder(
                    null,
                    "Next Server",
                    nextServerIntent
                ).build()
            )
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
        stopTunnel("VPN permission was revoked by system or another VPN app.")
        super.onRevoke()
    }

    override fun onDestroy() {
        networkCallback?.let { cb ->
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { cm?.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CONNECT = "com.zeno.vpn.ACTION_CONNECT"
        const val ACTION_DISCONNECT = "com.zeno.vpn.ACTION_DISCONNECT"
        const val ACTION_NEXT_SERVER = "com.zeno.vpn.ACTION_NEXT_SERVER"
        const val EXTRA_SERVER_ID = "extra_server_id"
        private const val NOTIFICATION_ID = 1001
    }
}
