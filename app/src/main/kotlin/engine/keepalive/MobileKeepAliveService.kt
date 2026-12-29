// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.keepalive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TrafficStats
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.ResultReceiver
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.R
import features.proxy.server.list.ProxySelectionActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MobileKeepAliveService : Service() {
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(serviceJob + Dispatchers.IO)
    private val stateLock = Any()

    private val notificationManager: NotificationManager? by lazy {
        getSystemService(NotificationManager::class.java)
    }
    private val connectivityManager: ConnectivityManager? by lazy {
        getSystemService(ConnectivityManager::class.java)
    }
    private val powerManager: PowerManager? by lazy {
        getSystemService(PowerManager::class.java)
    }

    @Volatile
    private var isDestroyed = false

    @Volatile
    private var foregroundStarted = false

    private var loopJob: Job? = null
    private var config = KeepAliveConfig()
    private var cachedEndpoints: List<KeepAliveEndpoint> = emptyList()
    private var endpointCursor: Int = 0
    private var lastResolveTimestampMs: Long = 0L
    private var pingCount: Long = 0L

    // Pulse timing survives loop restarts, so a screen toggle does not cause an extra pulse.
    private var pulseForced = true
    private var lastAttemptElapsedMs = 0L
    private var consecutiveFailures = 0
    private var mobileBytesAfterPulse = -1L
    private var notificationTitle = ""
    private var notificationText = ""
    private var lastSnapshot = KeepAliveStatusSnapshot()
    private val recentLines = ArrayDeque<String>(MaxRecentLogLines)

    @Volatile
    private var cellularNetwork: Network? = null

    @Volatile
    private var defaultNetwork: Network? = null

    @Volatile
    private var defaultIsWifi = false

    @Volatile
    private var isScreenInteractive = true

    private var receiversRegistered = false

    private val cellularCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (isDestroyed) return
            cellularNetwork = network.reuseInstance(cellularNetwork)
            triggerLoopRestart()
        }

        override fun onLost(network: Network) {
            if (isDestroyed) return
            if (cellularNetwork == network) {
                cellularNetwork = null
                triggerLoopRestart()
            }
        }
    }

    private val defaultNetworkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (isDestroyed) return
            defaultNetwork = network.reuseInstance(defaultNetwork)
            syncNetworkCapabilities()
            triggerLoopRestart()
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (isDestroyed) return
            defaultNetwork = network.reuseInstance(defaultNetwork)
            val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            if (isWifi != defaultIsWifi) {
                defaultIsWifi = isWifi
                triggerLoopRestart()
            }
        }

        override fun onLost(network: Network) {
            if (isDestroyed) return
            if (defaultNetwork == network) {
                defaultNetwork = null
                defaultIsWifi = false
                triggerLoopRestart()
            }
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (isDestroyed) return
            val interactive = when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> true
                Intent.ACTION_SCREEN_OFF -> false
                else -> powerManager?.isInteractive ?: true
            }
            if (interactive != isScreenInteractive) {
                isScreenInteractive = interactive
                if (interactive) publishDeferredStatus()
                triggerLoopRestart(forcePulse = false)
            }
        }
    }

    private val contentIntent: PendingIntent by lazy {
        PendingIntent.getActivity(
            this,
            0,
            ProxySelectionActivity.launchIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private val stopPendingIntent: PendingIntent by lazy {
        PendingIntent.getService(
            this,
            1,
            stopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    override fun onCreate() {
        super.onCreate()
        isDestroyed = false
        createNotificationChannel()
        isScreenInteractive = try {
            powerManager?.isInteractive ?: true
        } catch (_: Throwable) {
            true
        }
        syncNetworkCapabilities()
        registerObservers()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Handle explicit stop actions first; if a previous startForegroundService() hasn't
        // reached startForeground() yet, call it safely before stopping to avoid ANR/FGS crash.
        if (intent?.action == ActionStop) {
            val inFg = if (!foregroundStarted) ensureForegroundNotification() else true
            intent.acknowledgeKeepAliveStart()
            stopAndReport(startId, emitStopped = inFg)
            return START_NOT_STICKY
        }

        // Guard against null-intent restarts (system killed process while idle).
        if (intent == null) {
            val active = synchronized(stateLock) { config.enabled }
            if (!active) {
                stopAndReport(startId)
                return START_NOT_STICKY
            }
        }

        // Every startForegroundService() request must reach startForeground() before stopping.
        val inForeground = ensureForegroundNotification()
        intent?.acknowledgeKeepAliveStart()
        if (!inForeground) {
            stopAndReport(startId, emitStopped = false)
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ActionQueryStatus -> {
                val snapshot = synchronized(stateLock) { lastSnapshot.copy(isRunning = config.enabled) }
                emitStatus(snapshot)
                return START_NOT_STICKY
            }

            ActionPingNow -> {
                val enabled = synchronized(stateLock) {
                    intent.extractConfig()?.let { next -> config = next }
                    if (config.enabled) {
                        cachedEndpoints = emptyList()
                        endpointCursor = 0
                        true
                    } else {
                        false
                    }
                }
                if (!enabled) {
                    stopAndReport(startId)
                    return START_NOT_STICKY
                }
                triggerLoopRestart()
                return START_NOT_STICKY
            }

            else -> {
                val nextConfig = intent?.extractConfig()
                val enabled = synchronized(stateLock) {
                    if (nextConfig != null) {
                        if (!nextConfig.enabled) {
                            config = nextConfig
                            false
                        } else {
                            val resolveNeeded = nextConfig.mode != config.mode ||
                                nextConfig.customHost != config.customHost ||
                                nextConfig.pulseMode != config.pulseMode
                            config = nextConfig
                            if (resolveNeeded) {
                                cachedEndpoints = emptyList()
                                endpointCursor = 0
                            }
                            true
                        }
                    } else {
                        config.enabled
                    }
                }
                if (!enabled) {
                    stopAndReport(startId)
                    return START_NOT_STICKY
                }
                triggerLoopRestart()
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        isDestroyed = true
        unregisterObservers()
        synchronized(stateLock) {
            config = config.copy(enabled = false)
            loopJob?.cancel()
            loopJob = null
        }
        serviceScope.cancel()
        foregroundStarted = false
        try {
            notificationManager?.cancel(NotificationId)
        } catch (_: Throwable) {
        }
        val shouldEmitStopped = synchronized(stateLock) { lastSnapshot.lastError == null }
        if (shouldEmitStopped) {
            emitStatus(KeepAliveStatusSnapshot(isRunning = false, networkLabel = "Stopped"))
        }
        super.onDestroy()
    }

    private fun registerObservers() {
        if (receiversRegistered) return
        receiversRegistered = true
        val cm = connectivityManager
        if (cm != null) {
            try {
                val cellReq = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(cellReq, cellularCallback)
            } catch (_: Throwable) {
            }
            try {
                cm.registerDefaultNetworkCallback(defaultNetworkCallback)
            } catch (_: Throwable) {
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        try {
            ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (_: Throwable) {
        }
    }

    private fun unregisterObservers() {
        if (!receiversRegistered) return
        receiversRegistered = false
        val cm = connectivityManager
        if (cm != null) {
            try {
                cm.unregisterNetworkCallback(cellularCallback)
            } catch (_: Throwable) {
            }
            try {
                cm.unregisterNetworkCallback(defaultNetworkCallback)
            } catch (_: Throwable) {
            }
        }
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Throwable) {
        }
    }

    private fun syncNetworkCapabilities() {
        val cm = connectivityManager ?: return
        val active = try {
            cm.activeNetwork
        } catch (_: Throwable) {
            null
        }
        defaultNetwork = active?.reuseInstance(defaultNetwork)
        val caps = active?.let {
            try {
                cm.getNetworkCapabilities(it)
            } catch (_: Throwable) {
                null
            }
        }
        defaultIsWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true) {
            cellularNetwork = active.reuseInstance(cellularNetwork)
        }
    }

    /** Every Network object owns its HTTP connection pool, so an equal one must not replace the current one. */
    private fun Network.reuseInstance(current: Network?): Network = if (this == current) current else this

    private fun triggerLoopRestart(forcePulse: Boolean = true) {
        synchronized(stateLock) {
            if (isDestroyed || !config.enabled) return
            if (forcePulse) {
                pulseForced = true
                consecutiveFailures = 0
            }
            loopJob?.cancel()
            loopJob = serviceScope.launch {
                runKeepAliveLoop()
            }
        }
    }

    private suspend fun runKeepAliveLoop() {
        while (serviceScope.isActive && !isDestroyed) {
            val currentConfig = synchronized(stateLock) { config }
            if (!currentConfig.enabled) break

            try {
                syncNetworkCapabilities()
                val cellNet = cellularNetwork
                val activeNet = defaultNetwork

                // When Mobile Data Only is enabled, bind directly to cellularNetwork even if a VPN is active;
                // pause only if there is no cellular network or Wi-Fi is the active non-VPN default.
                val targetNetwork: Network?
                val netLabel: String
                if (currentConfig.cellularOnly) {
                    if (cellNet == null || defaultIsWifi) {
                        val waitingMsg = if (defaultIsWifi) {
                            "Paused on Wi-Fi (Mobile Only)"
                        } else {
                            "Waiting for Mobile Data..."
                        }
                        updateNotification(title = "Asterisk Keep-Alive", text = waitingMsg)
                        val snapshot = synchronized(stateLock) {
                            KeepAliveStatusSnapshot(
                                isRunning = true,
                                activeHost = cachedEndpoints.getOrNull(endpointCursor)?.displayHost.orEmpty(),
                                probeMethod = "Standby",
                                networkLabel = if (defaultIsWifi) "Wi-Fi" else "No Cellular",
                                waitingForCellular = true,
                                pingCount = pingCount,
                                recentLog = snapshotRecentLogLocked(),
                            )
                        }
                        emitStatus(snapshot)
                        synchronized(stateLock) { pulseForced = true }
                        delay(StandbyRecheckMs)
                        continue
                    }
                    targetNetwork = cellNet
                    netLabel = "Mobile Data"
                } else {
                    targetNetwork = cellNet ?: activeNet
                    if (targetNetwork == null) {
                        updateNotification(title = "Asterisk Keep-Alive", text = "Waiting for network...")
                        val snapshot = synchronized(stateLock) {
                            KeepAliveStatusSnapshot(
                                isRunning = true,
                                probeMethod = "Standby",
                                networkLabel = "No Network",
                                waitingForCellular = true,
                                pingCount = pingCount,
                                recentLog = snapshotRecentLogLocked(),
                            )
                        }
                        emitStatus(snapshot)
                        synchronized(stateLock) { pulseForced = true }
                        delay(StandbyRecheckMs)
                        continue
                    }
                    netLabel = if (defaultIsWifi && cellNet == null) "Wi-Fi" else if (cellNet != null) "Mobile Data" else "Active Net"
                }

                val waitMs = remainingPulseDelayMs(currentConfig)
                if (waitMs > 0L) {
                    delay(waitMs)
                    continue
                }
                if (beginPulse(usesMobileData = cellNet != null)) continue

                val now = System.currentTimeMillis()
                val needsResolve = synchronized(stateLock) {
                    cachedEndpoints.isEmpty() || (now - lastResolveTimestampMs) > ResolveTtlMs
                }
                if (needsResolve) {
                    val resolvingSnapshot = synchronized(stateLock) {
                        lastSnapshot.copy(
                            isRunning = true,
                            probeMethod = "Resolving...",
                            networkLabel = netLabel,
                            waitingForCellular = false,
                        )
                    }
                    emitStatus(resolvingSnapshot)
                    val resolved = KeepAliveTargetResolver.resolveOrderedEndpoints(
                        mode = currentConfig.mode,
                        pulseMode = currentConfig.pulseMode,
                        customTarget = currentConfig.customHost,
                        network = targetNetwork,
                    )
                    synchronized(stateLock) {
                        cachedEndpoints = resolved
                        endpointCursor = 0
                        lastResolveTimestampMs = System.currentTimeMillis()
                    }
                }

                val endpoint = synchronized(stateLock) {
                    cachedEndpoints.getOrNull(endpointCursor)
                }
                if (endpoint == null) {
                    val noEpSnapshot = synchronized(stateLock) {
                        lastSnapshot.copy(
                            isRunning = true,
                            probeMethod = "No Endpoints",
                            networkLabel = netLabel,
                            lastError = "Could not discover Speedtest/Fast.com servers",
                        )
                    }
                    emitStatus(noEpSnapshot)
                    finishPulse(succeeded = false)
                    continue
                }

                val outcome = KeepAliveProbe.executeHttpPulse(
                    endpoint = endpoint,
                    targetBytes = currentConfig.pulseMode.targetBytes,
                    network = targetNetwork,
                )

                if (outcome.latencyMs != null && outcome.error == null) {
                    val speedStr = formatKeepAliveSpeed(outcome.speedMbps)
                    val bytesStr = formatKeepAliveBytes(outcome.bytesTransferred)
                    val logEntry = "✓ ${outcome.host} · ${outcome.latencyMs}ms · $bytesStr ($speedStr)"
                    val snapshot = synchronized(stateLock) {
                        pingCount += 1L
                        appendLogLocked(logEntry)
                        KeepAliveStatusSnapshot(
                            isRunning = true,
                            activeHost = outcome.host,
                            activeUrl = outcome.url,
                            lastLatencyMs = outcome.latencyMs,
                            lastSpeedMbps = outcome.speedMbps,
                            lastBytes = outcome.bytesTransferred,
                            lastHttpCode = outcome.httpCode,
                            probeMethod = outcome.method,
                            networkLabel = netLabel,
                            waitingForCellular = false,
                            pingCount = pingCount,
                            lastSuccessEpochMs = System.currentTimeMillis(),
                            lastError = null,
                            recentLog = snapshotRecentLogLocked(),
                        )
                    }

                    updateNotification(
                        title = "Keep-Alive · ${outcome.host}",
                        text = "${outcome.latencyMs} ms · $bytesStr · $speedStr ($netLabel)",
                    )
                    emitStatus(snapshot)
                    finishPulse(succeeded = true)
                } else {
                    val failMsg = outcome.error ?: "HTTP ${outcome.httpCode}"
                    val snapshot = synchronized(stateLock) {
                        appendLogLocked("✕ ${outcome.host} · $failMsg")
                        // Rotate immediately to the next discovered endpoint, re-resolve if exhausted
                        if (endpointCursor + 1 < cachedEndpoints.size) {
                            endpointCursor += 1
                        } else {
                            cachedEndpoints = emptyList()
                            endpointCursor = 0
                        }
                        KeepAliveStatusSnapshot(
                            isRunning = true,
                            activeHost = outcome.host,
                            activeUrl = outcome.url,
                            lastLatencyMs = null,
                            lastSpeedMbps = null,
                            lastBytes = 0L,
                            lastHttpCode = outcome.httpCode,
                            probeMethod = outcome.method,
                            networkLabel = netLabel,
                            waitingForCellular = false,
                            pingCount = pingCount,
                            lastError = failMsg,
                            recentLog = snapshotRecentLogLocked(),
                        )
                    }
                    updateNotification(
                        title = "Keep-Alive · Failover",
                        text = "$failMsg — switching endpoint...",
                    )
                    emitStatus(snapshot)
                    finishPulse(succeeded = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                synchronized(stateLock) {
                    appendLogLocked("✕ ${t.message?.take(48) ?: "Error"}")
                    pulseForced = false
                }
                finishPulse(succeeded = false)
            }
        }
    }

    private fun remainingPulseDelayMs(currentConfig: KeepAliveConfig): Long = synchronized(stateLock) {
        if (pulseForced) return@synchronized 0L
        val delaySeconds = nextKeepAliveDelaySeconds(currentConfig, isScreenInteractive, consecutiveFailures)
        lastAttemptElapsedMs + delaySeconds * 1_000L - SystemClock.elapsedRealtime()
    }

    /** Returns true when other traffic already kept the mobile bearer warm and this pulse can be skipped. */
    private fun beginPulse(usesMobileData: Boolean): Boolean = synchronized(stateLock) {
        val forced = pulseForced
        pulseForced = false
        lastAttemptElapsedMs = SystemClock.elapsedRealtime()
        if (forced || consecutiveFailures > 0 || !usesMobileData) return@synchronized false
        val currentBytes = mobileTrafficBytes()
        val skip = hasRecentMobileTraffic(mobileBytesAfterPulse, currentBytes)
        if (skip) mobileBytesAfterPulse = currentBytes
        skip
    }

    private fun finishPulse(succeeded: Boolean) {
        synchronized(stateLock) {
            lastAttemptElapsedMs = SystemClock.elapsedRealtime()
            consecutiveFailures = if (succeeded) 0 else consecutiveFailures + 1
            mobileBytesAfterPulse = mobileTrafficBytes()
        }
    }

    private fun mobileTrafficBytes(): Long {
        val received = TrafficStats.getMobileRxBytes()
        val sent = TrafficStats.getMobileTxBytes()
        return if (received < 0L || sent < 0L) -1L else received + sent
    }

    private fun appendLogLocked(entry: String) {
        val clipped = entry.take(MaxLogLineLength)
        if (recentLines.size >= MaxRecentLogLines) {
            recentLines.removeFirst()
        }
        recentLines.addLast(clipped)
    }

    private fun snapshotRecentLogLocked(): String {
        return if (recentLines.isEmpty()) "" else recentLines.joinToString("\n")
    }

    private fun stopAndReport(startId: Int, emitStopped: Boolean = true) {
        synchronized(stateLock) {
            config = config.copy(enabled = false)
            loopJob?.cancel()
            loopJob = null
        }
        if (emitStopped) {
            emitStatus(KeepAliveStatusSnapshot(isRunning = false, networkLabel = "Stopped"))
        }
        if (foregroundStarted) {
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Throwable) {
            }
            foregroundStarted = false
        }
        try {
            notificationManager?.cancel(NotificationId)
        } catch (_: Throwable) {
        }
        stopSelf(startId)
    }

    private fun ensureForegroundNotification(): Boolean {
        if (foregroundStarted) return true
        return try {
            val notification = buildNotification(
                title = "Asterisk Keep-Alive",
                text = "Connecting to Speedtest / Fast.com...",
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NotificationId,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NotificationId, notification)
            }
            foregroundStarted = true
            true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            foregroundStarted = false
            val reason = error.javaClass.simpleName.ifBlank { "ForegroundServiceError" }
            emitStatus(
                KeepAliveStatusSnapshot(
                    isRunning = false,
                    networkLabel = "Blocked",
                    lastError = "Unable to start foreground service ($reason)",
                ),
            )
            false
        }
    }

    /** Nobody sees status changes while the screen is off, so they are published on wake-up. */
    private fun publishDeferredStatus() {
        val [snapshot, title, text] = synchronized(stateLock) {
            if (!config.enabled) return
            Triple(lastSnapshot, notificationTitle, notificationText)
        }
        if (title.isNotEmpty()) updateNotification(title, text)
        emitStatus(snapshot)
    }

    private fun updateNotification(title: String, text: String) {
        synchronized(stateLock) {
            notificationTitle = title
            notificationText = text
        }
        if (isDestroyed || !foregroundStarted || !isScreenInteractive) return
        try {
            notificationManager?.notify(NotificationId, buildNotification(title, text))
        } catch (_: Throwable) {
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        return Notification.Builder(this, ChannelId)
            .setSmallIcon(R.drawable.ic_qs_proxy)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
            }
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .addAction(
                Notification.Action.Builder(
                    null,
                    "Stop",
                    stopPendingIntent,
                ).build(),
            )
            .build()
    }

    private fun createNotificationChannel() {
        try {
            val channel = NotificationChannel(
                ChannelId,
                "Mobile Keep-Alive",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
                description = "Sends lightweight HTTP/HTTPS Speedtest/Fast.com pulses to keep mobile data alive"
            }
            notificationManager?.createNotificationChannel(channel)
        } catch (_: Throwable) {
        }
    }

    private fun emitStatus(snapshot: KeepAliveStatusSnapshot) {
        synchronized(stateLock) {
            lastSnapshot = snapshot
        }
        if (snapshot.isRunning && !isScreenInteractive) return
        try {
            val broadcast = Intent(ActionStatusBroadcast)
                .setPackage(packageName)
                .putExtra(ExtraStatusRunning, snapshot.isRunning)
                .putExtra(ExtraStatusHost, snapshot.activeHost)
                .putExtra(ExtraStatusUrl, snapshot.activeUrl)
                .putExtra(ExtraStatusLatencyMs, snapshot.lastLatencyMs ?: -1L)
                .putExtra(ExtraStatusSpeedMbps, snapshot.lastSpeedMbps ?: -1.0)
                .putExtra(ExtraStatusBytes, snapshot.lastBytes)
                .putExtra(ExtraStatusHttpCode, snapshot.lastHttpCode)
                .putExtra(ExtraStatusMethod, snapshot.probeMethod)
                .putExtra(ExtraStatusNetwork, snapshot.networkLabel)
                .putExtra(ExtraStatusWaitingCellular, snapshot.waitingForCellular)
                .putExtra(ExtraStatusPingCount, snapshot.pingCount)
                .putExtra(ExtraStatusLastSuccessMs, snapshot.lastSuccessEpochMs)
                .putExtra(ExtraStatusError, snapshot.lastError)
                .putExtra(ExtraStatusRecentLog, snapshot.recentLog)
            sendBroadcast(broadcast)
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val ActionStartOrUpdate = "org.asterisk.zcc.ang.action.KEEP_ALIVE_START"
        const val ActionStop = "org.asterisk.zcc.ang.action.KEEP_ALIVE_STOP"
        const val ActionPingNow = "org.asterisk.zcc.ang.action.KEEP_ALIVE_PING_NOW"
        const val ActionQueryStatus = "org.asterisk.zcc.ang.action.KEEP_ALIVE_QUERY_STATUS"
        const val ActionStatusBroadcast = "org.asterisk.zcc.ang.action.KEEP_ALIVE_STATUS"

        private const val ChannelId = "asterisk_mobile_keep_alive"
        private const val NotificationId = 4107
        private const val ResolveTtlMs = 6 * 60 * 60 * 1_000L

        // Network callbacks end the standby; this only covers a missed one.
        private const val StandbyRecheckMs = 15 * 60 * 1_000L
        private const val MaxRecentLogLines = 4
        private const val MaxLogLineLength = 120
        private const val ExtraStartAcknowledgement = "ka_start_ack"

        private const val ExtraEnabled = "ka_enabled"
        private const val ExtraModeId = "ka_mode"
        private const val ExtraPulseModeId = "ka_pulse_mode"
        private const val ExtraCustomHost = "ka_custom_host"
        private const val ExtraIntervalSeconds = "ka_interval_sec"
        private const val ExtraCellularOnly = "ka_cellular_only"
        private const val ExtraScreenOffBackoff = "ka_screen_off_backoff"

        const val ExtraStatusRunning = "ka_status_running"
        const val ExtraStatusHost = "ka_status_host"
        const val ExtraStatusUrl = "ka_status_url"
        const val ExtraStatusLatencyMs = "ka_status_latency_ms"
        const val ExtraStatusSpeedMbps = "ka_status_speed_mbps"
        const val ExtraStatusBytes = "ka_status_bytes"
        const val ExtraStatusHttpCode = "ka_status_http_code"
        const val ExtraStatusMethod = "ka_status_method"
        const val ExtraStatusNetwork = "ka_status_network"
        const val ExtraStatusWaitingCellular = "ka_status_waiting_cellular"
        const val ExtraStatusPingCount = "ka_status_ping_count"
        const val ExtraStatusLastSuccessMs = "ka_status_last_success_ms"
        const val ExtraStatusError = "ka_status_error"
        const val ExtraStatusRecentLog = "ka_status_recent_log"

        private val requests = KeepAliveServiceRequests()

        fun startOrUpdate(context: Context, config: KeepAliveConfig): Boolean {
            if (!config.enabled) {
                stop(context)
                return true
            }
            val appContext = context.applicationContext
            return requests.start { acknowledgement ->
                tryStartKeepAliveService {
                    val intent = Intent(appContext, MobileKeepAliveService::class.java)
                        .setAction(ActionStartOrUpdate)
                        .putConfig(config)
                        .putExtra(ExtraStartAcknowledgement, acknowledgement)
                    ContextCompat.startForegroundService(appContext, intent)
                }
            }
        }

        fun pingNow(context: Context, config: KeepAliveConfig): Boolean {
            val appContext = context.applicationContext
            return requests.start { acknowledgement ->
                tryStartKeepAliveService {
                    val intent = Intent(appContext, MobileKeepAliveService::class.java)
                        .setAction(ActionPingNow)
                        .putConfig(config.copy(enabled = true))
                        .putExtra(ExtraStartAcknowledgement, acknowledgement)
                    ContextCompat.startForegroundService(appContext, intent)
                }
            }
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            requests.stop {
                try {
                    appContext.stopService(Intent(appContext, MobileKeepAliveService::class.java))
                } catch (_: Throwable) {
                }
            }
        }

        fun stopIntent(context: Context): Intent {
            return Intent(context, MobileKeepAliveService::class.java).setAction(ActionStop)
        }

        private fun Intent.acknowledgeKeepAliveStart() {
            try {
                @Suppress("DEPRECATION")
                getParcelableExtra<ResultReceiver>(ExtraStartAcknowledgement)?.send(0, null)
            } catch (_: Throwable) {
            }
        }

        private fun Intent.putConfig(config: KeepAliveConfig): Intent {
            return putExtra(ExtraEnabled, config.enabled)
                .putExtra(ExtraModeId, config.mode.id)
                .putExtra(ExtraPulseModeId, config.pulseMode.id)
                .putExtra(ExtraCustomHost, config.customHost)
                .putExtra(ExtraIntervalSeconds, config.sanitizedIntervalSeconds)
                .putExtra(ExtraCellularOnly, config.cellularOnly)
                .putExtra(ExtraScreenOffBackoff, config.screenOffBackoff)
        }

        private fun Intent.extractConfig(): KeepAliveConfig? {
            if (!hasExtra(ExtraEnabled) && !hasExtra(ExtraModeId)) return null
            return KeepAliveConfig(
                enabled = getBooleanExtra(ExtraEnabled, false),
                mode = KeepAliveTargetMode.fromId(getIntExtra(ExtraModeId, 0)),
                pulseMode = KeepAlivePulseMode.fromId(getIntExtra(ExtraPulseModeId, KeepAlivePulseMode.Warm.id)),
                customHost = getStringExtra(ExtraCustomHost).orEmpty(),
                intervalSeconds = getIntExtra(ExtraIntervalSeconds, DefaultKeepAliveIntervalSeconds),
                cellularOnly = getBooleanExtra(ExtraCellularOnly, true),
                screenOffBackoff = getBooleanExtra(ExtraScreenOffBackoff, true),
            )
        }
    }
}

internal fun tryStartKeepAliveService(start: () -> Unit): Boolean {
    return try {
        start()
        true
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        false
    }
}

/**
 * Serializes start and stop requests for [MobileKeepAliveService] in `:service`.
 * If `stop()` is requested while a `startForegroundService()` call has not yet reached
 * `startForeground()`, the stop is deferred until acknowledged (or timeout) to prevent
 * `ForegroundServiceDidNotStartInTimeException`.
 */
internal class KeepAliveServiceRequests(
    private val scheduleTimeout: (timeoutMs: Long, action: () -> Unit) -> Unit = { timeoutMs, action ->
        Handler(Looper.getMainLooper()).postDelayed(action, timeoutMs)
    },
    private val createAcknowledgement: (onAck: () -> Unit) -> ResultReceiver? = { onAck ->
        object : ResultReceiver(null) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) = onAck()
        }
    },
) {
    private val lock = Any()
    private val pendingStarts = mutableSetOf<Any>()
    private var deferredStop: (() -> Unit)? = null
    private var stopped = false

    fun start(requestStart: (acknowledgement: ResultReceiver?) -> Boolean): Boolean {
        synchronized(lock) {
            deferredStop = null
            stopped = false
            val token = Any()
            val ack = createAcknowledgement { acknowledge(token) }
            if (!requestStart(ack)) return false
            pendingStarts += token
            scheduleTimeout(StartAcknowledgementTimeoutMillis) { acknowledge(token) }
            return true
        }
    }

    fun stop(stopService: () -> Unit): Boolean {
        synchronized(lock) {
            if (stopped) return false
            stopped = true
            if (pendingStarts.isEmpty()) stopService() else deferredStop = stopService
            return true
        }
    }

    private fun acknowledge(token: Any) {
        val stop = synchronized(lock) {
            if (!pendingStarts.remove(token) || pendingStarts.isNotEmpty()) return
            deferredStop.also { deferredStop = null }
        }
        stop?.invoke()
    }

    private companion object {
        const val StartAcknowledgementTimeoutMillis = 15_000L
    }
}
