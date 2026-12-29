// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalNavigator
import app.collectAppState
import app.modes.ProxyAppListModeBlacklist
import app.modes.ProxyAppListModeWhitelist
import app.navigation.Route
import engine.network.toPortOrNull
import engine.proxy.ProxyServiceResult
import engine.proxy.latency.ProxyServerLatencyTestMode
import engine.proxy.latency.ProxyServerLatencyTestResult
import features.settings.usecase.SwitchRunModeResult
import features.vless.MonthlyDataUsageSnapshot
import features.vless.MonthlyDataUsageStore
import features.vless.PhysicalThroughputSampler
import features.vless.RootTransportMode
import features.vless.VpnExitIpChecker
import features.vless.VpnExitIpInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Refresh

/** Last results, kept above the pager so that changing tabs doesn't repeat the network requests. */
@Stable
class VlessConnectionResults {
    internal var ping by mutableStateOf<ProxyServerLatencyTestResult?>(null)
    internal var pingServerId: Int? = null
    internal var exitIp by mutableStateOf<VpnExitIpInfo?>(null)
    internal var exitIpServerId: Int? = null
}

@Composable
fun VlessHomeScreen(
    results: VlessConnectionResults,
    batterySaverEnabled: Boolean,
    contentPadding: PaddingValues,
    onNavigateToServers: () -> Unit,
    onNavigateToApps: () -> Unit,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalVlessColors.current
    val services = LocalAppServices.current
    val navigator = LocalNavigator.current
    val controller = services.vlessRootController
    val state by controller.uiState.collectAsState()
    val connectedSince by controller.connectedSinceElapsedMs.collectAsState()
    val keepAliveController = services.mobileKeepAliveController
    val keepAliveUi by keepAliveController.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val appState by LocalAppStateStore.current.collectAppState()
    val context = LocalContext.current

    var isToggling by remember { mutableStateOf(false) }
    var showKeepAliveSheet by remember { mutableStateOf(false) }
    var isTestingPing by remember { mutableStateOf(false) }
    var isFetchingExitIp by remember { mutableStateOf(false) }
    var exitIpError by remember { mutableStateOf<String?>(null) }
    var hideExitIp by remember { mutableStateOf(false) }

    val fetchExitIp: suspend () -> Unit = {
        isFetchingExitIp = true
        exitIpError = null
        try {
            VpnExitIpChecker.fetch(
                fallbackProxyPort = appState.localProxyPort.toPortOrNull(),
                fallbackProxyUsername = appState.localProxyUsername.trim(),
                fallbackProxyPassword = appState.localProxyPassword,
            ).onSuccess { results.exitIp = it }
                .onFailure { exitIpError = it.message?.take(48) ?: "Lookup failed" }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            exitIpError = t.message?.take(48) ?: "Lookup failed"
        } finally {
            isFetchingExitIp = false
        }
    }

    LaunchedEffect(Unit) {
        controller.refreshRootStatus()
        controller.refreshNormalVpnStatus()
    }

    LaunchedEffect(state.selectedServer?.id) {
        val serverId = state.selectedServer?.id
        if (results.pingServerId != serverId) {
            results.ping = null
            results.pingServerId = serverId
        }
    }

    // Looked up once after connecting; there is no background polling.
    LaunchedEffect(state.isRunning, state.selectedServer?.id) {
        val serverId = state.selectedServer?.id
        if (state.isRunning && results.exitIp != null && results.exitIpServerId == serverId) return@LaunchedEffect
        results.exitIp = null
        results.exitIpServerId = serverId
        exitIpError = null
        if (state.isRunning) {
            delay(1_200L)
            fetchExitIp()
        }
    }

    val selectedServer = state.selectedServer
    val pingResult = results.ping

    val testPing: suspend (Int) -> Unit = { serverId ->
        isTestingPing = true
        try {
            results.ping = controller.testLatency(
                serverId = serverId,
                mode = ProxyServerLatencyTestMode.RealConnection,
            )
        } finally {
            isTestingPing = false
        }
    }

    val toggleConnection: () -> Unit = {
        if (selectedServer == null && !state.isRunning) {
            onNavigateToServers()
        } else {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            scope.launch {
                isToggling = true
                try {
                    val result = controller.toggle(services.requestVpnPermission)
                    isToggling = false
                    when (result) {
                        is ProxyServiceResult.Failed -> {
                            services.tipNotifier.show(result.error.message ?: "Couldn't connect")
                        }
                        ProxyServiceResult.MissingServer -> services.tipNotifier.show("Choose a server first")
                        is ProxyServiceResult.Success -> {
                            if (result.proxyRunning && selectedServer != null) testPing(selectedServer.id)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    services.tipNotifier.show(t.message ?: t.javaClass.simpleName)
                } finally {
                    isToggling = false
                }
            }
        }
    }

    val wash by animateColorAsState(
        targetValue = if (state.isRunning) colors.accentWash else colors.background,
        label = "connected-wash",
    )

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = contentPadding.calculateBottomPadding()),
        ) {
            val connectedFor = rememberConnectedFor(connectedSince.takeIf { state.isRunning })

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(wash)
                    .padding(
                        top = contentPadding.calculateTopPadding() + 40.dp,
                        start = ScreenEdge,
                        end = ScreenEdge,
                        bottom = 24.dp,
                    ),
            ) {
                Text(
                    text = when {
                        isToggling && state.isRunning -> "Disconnecting…"
                        isToggling -> "Connecting…"
                        state.isRunning -> "Connected"
                        selectedServer == null -> "No server yet"
                        else -> "Not connected"
                    },
                    style = MaterialTheme.typography.displaySmall,
                    color = colors.ink,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Text(
                    text = when {
                        selectedServer == null -> "Add one from a vless:// link or a QR code."
                        state.isRunning && connectedFor != null -> "to ${selectedServer.remarks} for $connectedFor"
                        state.isRunning || isToggling -> "to ${selectedServer.remarks}"
                        else -> "${selectedServer.remarks} is ready"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.muted,
                )
                Spacer(modifier = Modifier.height(24.dp))

                val buttonModifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
                if (state.isRunning) {
                    OutlinedButton(
                        onClick = toggleConnection,
                        enabled = !isToggling,
                        shape = ControlShape,
                        border = BorderStroke(1.dp, colors.faint),
                        modifier = buttonModifier,
                    ) {
                        Text("Disconnect", color = colors.ink, style = MaterialTheme.typography.titleMedium)
                    }
                } else {
                    Button(
                        onClick = toggleConnection,
                        enabled = !isToggling,
                        shape = ControlShape,
                        modifier = buttonModifier,
                    ) {
                        Text(
                            text = if (selectedServer == null) "Add a server" else "Connect",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }

            if (state.isRootMode && state.rootAvailable == false) {
                ListRow(
                    title = "No root access",
                    detail = "${state.transportMode.label()} needs it. VPN mode works without root.",
                    detailColor = colors.danger,
                ) {
                    TextAction(
                        label = "Use VPN mode",
                        onClick = {
                            scope.launch {
                                val result = controller.switchRootMode(RootTransportMode.VpnService)
                                if (result is SwitchRunModeResult.StopFailed) {
                                    services.tipNotifier.show(result.error.message ?: "Couldn't switch mode")
                                }
                            }
                        },
                    )
                }
            }
            state.lastError?.takeIf { it.isNotBlank() }?.let { error ->
                ListRow(
                    title = "Something went wrong",
                    detail = error,
                    detailColor = colors.danger,
                ) {
                    TextAction(label = "View logs", onClick = { navigator.push(Route.CoreLogs) })
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (selectedServer != null) {
                ListRow(
                    title = selectedServer.remarks,
                    detail = "${selectedServer.host}:${selectedServer.port}\n${selectedServer.connectionSummary()}",
                    onClick = onNavigateToServers,
                ) {
                    TextAction(label = "Change", onClick = onNavigateToServers)
                }

                val pingMs = (pingResult as? ProxyServerLatencyTestResult.Success)?.elapsedMillis
                ListRow(
                    title = "Ping",
                    value = when {
                        isTestingPing -> "Testing…"
                        pingMs != null -> "$pingMs ms"
                        pingResult != null -> "No reply"
                        else -> "Tap to test"
                    },
                    valueColor = if (!isTestingPing && pingMs == null && pingResult != null) colors.danger else null,
                    onClick = {
                        if (!isTestingPing) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch {
                                try {
                                    testPing(selectedServer.id)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (t: Throwable) {
                                    services.tipNotifier.show(t.message ?: "Couldn't test the server")
                                }
                            }
                        }
                    },
                )
            }

            if (state.isRunning) {
                ExitIpRow(
                    info = results.exitIp,
                    isLoading = isFetchingExitIp,
                    error = exitIpError,
                    hidden = hideExitIp,
                    onToggleHidden = { hideExitIp = !hideExitIp },
                    onRefresh = { if (!isFetchingExitIp) scope.launch { fetchExitIp() } },
                    onCopy = { ip ->
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("Public address", ip))
                        scope.launch { services.tipNotifier.show("Copied") }
                    },
                )

                if (!batterySaverEnabled) {
                    rememberDownloadRate(
                        hasActiveVpn = state.activeNormalVpn.hasActiveNormalVpn ||
                            !state.isRootMode ||
                            state.transportMode == RootTransportMode.Tun2Socks,
                    )?.let { rate -> ListRow(title = "Downloading at", value = rate) }
                }
            }

            MonthlyUsageRow(
                isRunning = state.isRunning,
                isRootMode = state.isRootMode,
                onReset = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    scope.launch { services.tipNotifier.show("Counting from zero again") }
                },
            )

            GroupDivider()

            ListRow(
                title = "Mode",
                value = state.transportMode.label(),
                onClick = onNavigateToSettings,
            )
            val selectedApps = state.selectedAppKeys.size
            ListRow(
                title = "Apps using the VPN",
                value = when (state.appSplitMode) {
                    ProxyAppListModeWhitelist -> "$selectedApps selected"
                    ProxyAppListModeBlacklist -> "All but $selectedApps"
                    else -> "All"
                },
                onClick = onNavigateToApps,
            )
            // In VPN mode the tunnel found here is this app's own, and Android allows only one at a time.
            if (state.isRootMode && state.activeNormalVpn.hasActiveNormalVpn) {
                ListRow(
                    title = "Another VPN is on",
                    detail = when {
                        !state.normalVpnCoexistenceEnabled -> "Asterisk isn't set to work alongside it."
                        state.activeNormalVpn.netMergeInstalled && !state.netMergeCoexistenceEnabled ->
                            "NetMerge's own traffic goes through Asterisk. If NetMerge stops working, change that in Settings."
                        else -> "Asterisk is leaving ${state.activeNormalVpn.interfaceNames.joinToString()} alone."
                    },
                    onClick = onNavigateToSettings,
                )
            }

            val keepAliveConfig = keepAliveUi.config
            val keepAliveStatus = keepAliveUi.status
            ListRow(
                title = "Keep mobile data awake",
                detail = when {
                    !keepAliveConfig.enabled -> "Works with or without the VPN"
                    keepAliveStatus.waitingForCellular -> "Waiting for mobile data"
                    keepAliveStatus.lastLatencyMs != null -> "Last reply in ${keepAliveStatus.lastLatencyMs} ms"
                    else -> "Every ${keepAliveConfig.sanitizedIntervalSeconds} seconds"
                },
                onClick = { showKeepAliveSheet = true },
            ) {
                PlainSwitch(
                    checked = keepAliveConfig.enabled,
                    onCheckedChange = { enabled ->
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        keepAliveController.setEnabled(enabled)
                    },
                    modifier = Modifier.padding(end = ActionPadding),
                )
            }
        }
        StatusBarCover(height = contentPadding.calculateTopPadding(), color = wash)
    }

    if (showKeepAliveSheet) {
        KeepAliveConfigSheet(onDismiss = { showKeepAliveSheet = false })
    }
}

@Composable
private fun ExitIpRow(
    info: VpnExitIpInfo?,
    isLoading: Boolean,
    error: String?,
    hidden: Boolean,
    onToggleHidden: () -> Unit,
    onRefresh: () -> Unit,
    onCopy: (String) -> Unit,
) {
    val colors = LocalVlessColors.current
    val outsideTunnel = info != null && !info.viaLocalProxy
    ListRow(
        title = "Public address",
        detail = when {
            isLoading -> "Looking it up…"
            info != null -> {
                val place = listOf(info.city, info.countryCode, info.org).filter(String::isNotBlank).joinToString(", ")
                val address = listOf(if (hidden) "Hidden" else info.ip, place).filter(String::isNotBlank).joinToString("\n")
                if (outsideTunnel) "$address\nChecked outside the VPN, so this may be your own address." else address
            }
            error != null -> error
            else -> "Not checked yet"
        },
        detailColor = if (!isLoading && (outsideTunnel || (info == null && error != null))) colors.danger else null,
        onClick = info?.let { { onCopy(it.ip) } },
    ) {
        if (info != null) {
            TextAction(label = if (hidden) "Show" else "Hide", onClick = onToggleHidden)
        }
        IconAction(
            symbol = MiuixIcons.Symbol.Refresh,
            description = "Look up the address again",
            onClick = onRefresh,
            enabled = !isLoading,
        )
    }
}

/** Physical mobile and Wi-Fi traffic, read only while the screen is visible. */
@Composable
private fun MonthlyUsageRow(
    isRunning: Boolean,
    isRootMode: Boolean,
    onReset: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var usage by remember {
        mutableStateOf(MonthlyDataUsageSnapshot(yearMonth = MonthlyDataUsageStore.currentYearMonth()))
    }
    val readUsage: suspend () -> Unit = {
        usage = withContext(Dispatchers.IO) {
            MonthlyDataUsageStore.sampleAndPersist(context, allowRootFallback = isRootMode)
        }
    }
    LaunchedEffect(lifecycle, isRunning, isRootMode) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { readUsage() }
    }

    val format = MonthlyDataUsageStore::formatBytes
    ListRow(
        title = "Data this month",
        detail = "${format(usage.mobileTotalBytes)} mobile, ${format(usage.wifiTotalBytes)} Wi-Fi\n" +
            "${format(usage.totalRxBytes)} down, ${format(usage.totalTxBytes)} up",
        value = format(usage.mobileTotalBytes + usage.wifiTotalBytes),
        onClick = { scope.launch { readUsage() } },
    ) {
        TextAction(
            label = "Reset",
            onClick = {
                scope.launch {
                    usage = withContext(Dispatchers.IO) {
                        MonthlyDataUsageStore.resetCurrentMonth(context, allowRootFallback = isRootMode)
                    }
                    onReset()
                }
            },
        )
    }
}

/** Updates once a minute, and only while the screen is visible. */
@Composable
private fun rememberConnectedFor(sinceElapsedMs: Long?): String? {
    val lifecycle = LocalLifecycleOwner.current
    var label by remember(sinceElapsedMs) {
        mutableStateOf(sinceElapsedMs?.let { formatConnectedFor(SystemClock.elapsedRealtime() - it) })
    }
    LaunchedEffect(sinceElapsedMs, lifecycle) {
        if (sinceElapsedMs == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val elapsed = SystemClock.elapsedRealtime() - sinceElapsedMs
                label = formatConnectedFor(elapsed)
                delay(60_000L - elapsed % 60_000L)
            }
        }
    }
    return label
}

/** Null until there are two readings to compare, or when the counters can't be read. */
@Composable
private fun rememberDownloadRate(hasActiveVpn: Boolean): String? {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var rate by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(hasActiveVpn, lifecycle) {
        rate = null
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var lastBytes = readPhysicalRxBytes(context, hasActiveVpn)
            var lastTimeMs = SystemClock.elapsedRealtime()
            while (true) {
                delay(3_000L)
                val nowBytes = readPhysicalRxBytes(context, hasActiveVpn)
                val nowTimeMs = SystemClock.elapsedRealtime()
                rate = if (lastBytes >= 0L && nowBytes >= lastBytes) {
                    val seconds = (nowTimeMs - lastTimeMs).coerceAtLeast(1L) / 1_000.0
                    formatBitRate((nowBytes - lastBytes) * 8.0 / seconds)
                } else {
                    null
                }
                lastBytes = nowBytes
                lastTimeMs = nowTimeMs
            }
        }
    }
    return rate
}

private suspend fun readPhysicalRxBytes(context: Context, hasActiveVpn: Boolean): Long {
    val isWifiActive = isPhysicalWifiActive(context.getSystemService(ConnectivityManager::class.java))
    return withContext(Dispatchers.IO) {
        PhysicalThroughputSampler.readPhysicalRxBytes(
            hasActiveVpn = hasActiveVpn,
            isWifiActive = isWifiActive,
            // Never spawn a root shell inside a repeating UI loop.
            isRootMode = false,
        )
    }
}

internal fun formatBitRate(bitsPerSecond: Double): String = when {
    bitsPerSecond >= 10_000_000.0 -> "%.0f Mbps".format(bitsPerSecond / 1_000_000.0)
    bitsPerSecond >= 1_000_000.0 -> "%.1f Mbps".format(bitsPerSecond / 1_000_000.0)
    else -> "%.0f Kbps".format(bitsPerSecond / 1_000.0)
}

private fun isPhysicalWifiActive(cm: ConnectivityManager?): Boolean {
    if (cm == null) return false
    return try {
        val active = cm.activeNetwork
        val activeCaps = active?.let { cm.getNetworkCapabilities(it) }
        if (activeCaps != null && !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            return activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        }
        // When a VPN is the default network, inspect underlying non-VPN networks for Wi-Fi.
        @Suppress("DEPRECATION")
        cm.allNetworks.any { net ->
            val caps = cm.getNetworkCapabilities(net) ?: return@any false
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    } catch (_: Throwable) {
        false
    }
}
