// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalNavigator
import app.LocalUpdateAppState
import app.collectAppState
import app.navigation.Route
import engine.proxy.isLocalProxyProtected
import engine.proxy.toLocalProxyOptions
import engine.proxy.withLocalProxyCredentials
import features.settings.LocalProxySettingsDraft
import features.settings.sheets.LocalProxySettingsBottomSheet
import features.settings.toLocalProxySettingsDraft
import features.settings.usecase.SwitchRunModeResult
import features.settings.withLocalProxySettings
import features.vless.RootTransportMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import system.ANDROID_PACKAGE_SCOPE_ALL
import system.InstalledPackageInfo
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Tune

@Composable
fun VlessSettingsScreen(
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val colors = LocalVlessColors.current
    val services = LocalAppServices.current
    val navigator = LocalNavigator.current
    val appState by LocalAppStateStore.current.collectAppState()
    val updateAppState = LocalUpdateAppState.current
    val controller = services.vlessRootController
    val state by controller.uiState.collectAsState()
    val keepAliveController = services.mobileKeepAliveController
    val keepAliveUi by keepAliveController.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current

    var showBypassPicker by remember { mutableStateOf(false) }
    var showKeepAliveSheet by remember { mutableStateOf(false) }
    var confirmPreset by remember { mutableStateOf(false) }
    var showLocalProxySheet by remember { mutableStateOf(false) }
    var localProxyDraft by remember { mutableStateOf(LocalProxySettingsDraft()) }

    LaunchedEffect(state.isRootMode) {
        if (!state.isRootMode) return@LaunchedEffect
        controller.checkRootStatus()
        controller.refreshNormalVpnStatus()
        controller.refreshLowLatencyTcpStatus()
    }

    val tap: () -> Unit = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    val switchMode: (RootTransportMode) -> Unit = { mode ->
        tap()
        val wasRunning = state.isRunning
        scope.launch {
            try {
                when (val result = controller.switchRootMode(mode)) {
                    is SwitchRunModeResult.RootUnavailable -> services.tipNotifier.show("Asterisk doesn't have root access")
                    is SwitchRunModeResult.StopFailed -> {
                        services.tipNotifier.show(result.error.message ?: "Couldn't stop the current mode")
                    }
                    is SwitchRunModeResult.Success -> services.tipNotifier.show(
                        if (wasRunning) "Switched to ${mode.label()}. Connect again to use it" else "Switched to ${mode.label()}",
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                services.tipNotifier.show(t.message ?: "Couldn't switch mode")
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                top = contentPadding.calculateTopPadding() + 12.dp,
                bottom = contentPadding.calculateBottomPadding(),
            ),
    ) {
        ScreenTitle(text = "Settings")
        if (state.isRootMode && state.rootAvailable == false) {
            ListRow(
                title = "No root access",
                detail = "Allow Asterisk in your root manager, then check again.",
                detailColor = colors.danger,
            ) {
                TextAction(label = "Check again", onClick = { scope.launch { controller.checkRootStatus() } })
            }
        }

        SectionTitle("Mode", modifier = Modifier.padding(top = 0.dp))
        Column(modifier = Modifier.selectableGroup()) {
            ChoiceRow(
                title = "VPN",
                detail = "Doesn't need root. Choose this if you aren't sure.",
                selected = state.transportMode == RootTransportMode.VpnService,
                onClick = { switchMode(RootTransportMode.VpnService) },
            )
            ChoiceRow(
                title = "TPROXY",
                detail = "Needs root. Uses the least battery.",
                selected = state.transportMode == RootTransportMode.Tproxy,
                onClick = { switchMode(RootTransportMode.Tproxy) },
            )
            ChoiceRow(
                title = "BPF2SOCKS",
                detail = "Needs root and a kernel with eBPF support.",
                selected = state.transportMode == RootTransportMode.Bpf2Socks,
                onClick = { switchMode(RootTransportMode.Bpf2Socks) },
            )
            ChoiceRow(
                title = "TUN2SOCKS",
                detail = "Needs root. Try it if the other root modes don't work.",
                selected = state.transportMode == RootTransportMode.Tun2Socks,
                onClick = { switchMode(RootTransportMode.Tun2Socks) },
            )
        }

        SectionTitle("Battery and speed")
        if (state.isRootMode) {
            ToggleRow(
                title = "Pause when the phone is idle",
                detail = "Experimental. Saves battery, but messages can arrive late. Also turns off live speed and access logs.",
                checked = state.lowBatteryModeEnabled,
                onCheckedChange = {
                    tap()
                    controller.setLowBatteryMode(it)
                },
            )
        }
        ToggleRow(
            title = "Live speed in the notification",
            detail = "Uses a little more battery.",
            checked = appState.enableTrafficStatsNotification,
            onCheckedChange = { enabled ->
                tap()
                updateAppState { current -> current.copy(enableTrafficStatsNotification = enabled) }
            },
        )
        if (state.isRootMode || state.lowLatencyTcpEnabled) {
            val tcpStatus = state.lowLatencyTcpStatus
            ToggleRow(
                title = "Tune the phone's TCP settings",
                detail = when {
                    tcpStatus.error != null -> "Couldn't apply: ${tcpStatus.error}"
                    state.lowLatencyTcpEnabled && !tcpStatus.bbrSupported -> "On. This kernel doesn't have BBR, so the gain is smaller."
                    state.lowLatencyTcpEnabled -> "On, using ${tcpStatus.congestionControl.ifBlank { "BBR" }}."
                    else -> "Can lower ping on busy networks. Turning it off puts the old values back."
                },
                detailColor = if (tcpStatus.error != null) colors.danger else null,
                checked = state.lowLatencyTcpEnabled,
                onCheckedChange = { enabled ->
                    tap()
                    scope.launch {
                        try {
                            val result = controller.setRootLowLatencyTcp(enabled)
                            services.tipNotifier.show(
                                when {
                                    result.error != null -> result.error
                                    enabled -> "TCP settings changed"
                                    else -> "Old TCP settings are back"
                                },
                            )
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            services.tipNotifier.show(t.message ?: "Couldn't change TCP settings")
                        }
                    }
                },
            )
        }
        ToggleRow(
            title = "Read website names",
            detail = "Rules that match websites need this. Turning it off saves some battery.",
            checked = appState.enableSniffing,
            onCheckedChange = { enabled ->
                tap()
                updateAppState { current -> current.copy(enableSniffing = enabled) }
            },
        )
        ListRow(
            title = "Use the fastest settings",
            detail = "Sends everything through the VPN and turns off extras.",
            onClick = { confirmPreset = true },
        )

        if (state.isRootMode) {
            SectionTitle("Other VPNs")
            ToggleRow(
                title = "Work alongside another VPN",
                detail = if (state.activeNormalVpn.hasActiveNormalVpn) {
                    "${state.activeNormalVpn.interfaceNames.joinToString()} is on now."
                } else {
                    "WireGuard, Proton and similar apps keep their own connection."
                },
                checked = state.normalVpnCoexistenceEnabled,
                onCheckedChange = {
                    tap()
                    controller.setNormalVpnCoexistence(it)
                },
            )
            if (state.activeNormalVpn.netMergeInstalled || state.netMergeCoexistenceEnabled) {
                ToggleRow(
                    title = "Leave NetMerge alone",
                    detail = if (state.netMergeCoexistenceEnabled) {
                        "NetMerge skips the VPN and uses your normal connection."
                    } else {
                        "NetMerge goes through the VPN. Turn this on if it stops working."
                    },
                    checked = state.netMergeCoexistenceEnabled,
                    onCheckedChange = {
                        tap()
                        controller.setNetMergeCoexistence(it)
                    },
                )
            }
            ListRow(
                title = "VPN apps to leave alone",
                value = state.normalVpnBypassPackages.size.takeIf { it > 0 }?.toString() ?: "None",
                onClick = { showBypassPicker = true },
            )
        }

        val keepAliveConfig = keepAliveUi.config
        val keepAliveStatus = keepAliveUi.status
        SectionTitle("Keep mobile data awake")
        ToggleRow(
            title = "Send a small request now and then",
            detail = when {
                !keepAliveConfig.enabled -> "Stops the network from putting your connection to sleep."
                keepAliveStatus.waitingForCellular -> "Waiting for mobile data."
                keepAliveStatus.lastLatencyMs != null -> "Last reply in ${keepAliveStatus.lastLatencyMs} ms."
                else -> "On."
            },
            checked = keepAliveConfig.enabled,
            onCheckedChange = {
                tap()
                keepAliveController.setEnabled(it)
            },
        )
        ListRow(
            title = "Where and how often",
            detail = "${keepAliveConfig.targetLabel()}, every ${keepAliveConfig.sanitizedIntervalSeconds} seconds",
            onClick = { showKeepAliveSheet = true },
        )
        ToggleRow(
            title = "Only on mobile data",
            detail = "Pauses on Wi-Fi.",
            checked = keepAliveConfig.cellularOnly,
            onCheckedChange = {
                tap()
                keepAliveController.setCellularOnly(it)
            },
        )
        ToggleRow(
            title = "Slow down with the screen off",
            detail = "At most one request every 5 minutes.",
            checked = keepAliveConfig.screenOffBackoff,
            onCheckedChange = {
                tap()
                keepAliveController.setScreenOffBackoff(it)
            },
        )

        SectionTitle("Local proxy")
        val localProxy = appState.toLocalProxyOptions()
        val reconnectHint = if (appState.proxyRunning) ". Reconnect to use it" else ""
        if (appState.isLocalProxyProtected) {
            ListRow(
                title = "Password is on",
                detail = "The username is ${localProxy.username}.",
            ) {
                TextAction(
                    label = "Copy password",
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        context.copySecret(localProxy.password)
                        scope.launch { services.tipNotifier.show("Password copied") }
                    },
                )
            }
        } else {
            ListRow(
                title = "No password",
                detail = "Any app on this phone can use your VPN. If you turn the password on, " +
                    "apps already using the proxy will need it.",
                detailColor = colors.danger,
            ) {
                TextAction(
                    label = "Turn on",
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        updateAppState { current -> current.withLocalProxyCredentials() }
                        scope.launch { services.tipNotifier.show("Password is on$reconnectHint") }
                    },
                )
            }
        }
        ListRow(
            title = "Address and port",
            value = "${localProxy.listenAddress}:${localProxy.port}",
            onClick = {
                localProxyDraft = appState.toLocalProxySettingsDraft()
                showLocalProxySheet = true
            },
        )

        GroupDivider(modifier = Modifier.padding(top = 8.dp))
        ListRow(title = "Subscriptions", onClick = { navigator.push(Route.SubscriptionGroupList) })
        ListRow(title = "Rule files", onClick = { navigator.push(Route.ResourceManagement) })
        ListRow(title = "Logs", onClick = { navigator.push(Route.CoreLogs) })
        ListRow(title = "About Asterisk", onClick = { navigator.push(Route.About) })
    }

    if (confirmPreset) {
        AlertDialog(
            onDismissRequest = { confirmPreset = false },
            title = { Text("Use the fastest settings?") },
            text = {
                Text(
                    "This replaces your routing rules, so all traffic goes through the VPN. " +
                        "It also turns off multiplexing, website names, live speed and access logs. " +
                        "Your old rules can't be brought back.",
                )
            },
            dismissButton = { TextButton(onClick = { confirmPreset = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmPreset = false
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        controller.applyLowBatteryFullSpeedPreset(fullSpeedGlobalRouting = true)
                        scope.launch { services.tipNotifier.show("Fastest settings are on") }
                    },
                ) {
                    Text("Replace my rules")
                }
            },
        )
    }

    LocalProxySettingsBottomSheet(
        show = showLocalProxySheet,
        runMode = appState.runMode,
        lockInboundProxyPort = appState.proxyRunning,
        draft = localProxyDraft,
        onDraftChange = { localProxyDraft = it },
        onDismissRequest = { showLocalProxySheet = false },
        onSave = {
            val draft = localProxyDraft
            val editedRunMode = appState.runMode
            updateAppState { current -> current.withLocalProxySettings(draft, editedRunMode) }
            showLocalProxySheet = false
        },
    )

    if (showBypassPicker) {
        var allPackages by remember { mutableStateOf<List<InstalledPackageInfo>>(emptyList()) }
        val pickerQueryState = rememberTextFieldState("")
        val pickerQuery = pickerQueryState.text.toString()
        var draftSelection by remember(state.normalVpnBypassPackages) {
            mutableStateOf(state.normalVpnBypassPackages.toSet())
        }

        LaunchedEffect(Unit) {
            val selfPkg = context.packageName
            allPackages = withContext(Dispatchers.IO) {
                runCatching {
                    services.packageCatalog.getCurrentUserPackagesInfo(ANDROID_PACKAGE_SCOPE_ALL)
                        .filterNot { it.packageName == selfPkg }
                        .distinctBy { it.packageName }
                        .sortedWith(
                            compareByDescending<InstalledPackageInfo> { it.packageName in draftSelection }
                                .thenBy { it.appLabel.ifBlank { it.packageName }.lowercase() },
                        )
                }.getOrDefault(emptyList())
            }
        }

        val visibleApps = remember(allPackages, pickerQuery) {
            val q = pickerQuery.trim().lowercase()
            if (q.isEmpty()) {
                allPackages
            } else {
                allPackages.filter {
                    it.appLabel.lowercase().contains(q) || it.packageName.lowercase().contains(q)
                }
            }
        }

        VlessSheet(onDismiss = { showBypassPicker = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "VPN apps to leave alone",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.ink,
                )
                Text(
                    text = "Traffic from the apps you tick won't go through Asterisk, so their own VPN keeps working.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted,
                )

                SearchField(state = pickerQueryState, hint = "Search apps")

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 340.dp),
                ) {
                    items(visibleApps, key = { it.packageName }) { pkg ->
                        val checked = pkg.packageName in draftSelection
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(
                                    value = checked,
                                    role = Role.Checkbox,
                                    onValueChange = { next ->
                                        draftSelection = if (next) {
                                            draftSelection + pkg.packageName
                                        } else {
                                            draftSelection - pkg.packageName
                                        }
                                    },
                                )
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pkg.appLabel.ifBlank { pkg.packageName },
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = pkg.packageName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        controller.setNormalVpnBypassPackages(draftSelection.sorted())
                        showBypassPicker = false
                        scope.launch {
                            services.tipNotifier.show("Saved")
                        }
                    },
                    shape = ControlShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                ) {
                    Text("Save", style = MaterialTheme.typography.titleMedium)
                }

                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }

    if (showKeepAliveSheet) {
        KeepAliveConfigSheet(onDismiss = { showKeepAliveSheet = false })
    }
}

/** Keeps the password out of the system's clipboard preview. */
private fun Context.copySecret(secret: String) {
    val clip = ClipData.newPlainText("Local proxy password", secret)
    clip.description.extras = PersistableBundle().apply { putBoolean(SensitiveClipExtra, true) }
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}

// ClipDescription.EXTRA_IS_SENSITIVE, which only exists as a constant from API 33.
private const val SensitiveClipExtra = "android.content.extra.IS_SENSITIVE"
