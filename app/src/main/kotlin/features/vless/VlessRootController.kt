// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless

import android.content.Context
import android.os.SystemClock
import app.AppState
import app.ProxyServerState
import app.modes.ProxyAppListModeBlacklist
import app.modes.ProxyAppListModeGlobal
import app.modes.ProxyAppListModeWhitelist
import app.modes.RunModeVpnService
import app.modes.isRootRunMode
import data.AndroidAppStateStore
import engine.proxy.AndroidProxyEngine
import engine.proxy.DenyVpnPermission
import engine.proxy.ProxyServiceResult
import engine.proxy.ProxyServiceUseCase
import engine.proxy.VpnPermissionRequester
import engine.proxy.latency.AndroidProxyLatencyTester
import engine.proxy.latency.ProxyServerLatencyTestMode
import engine.proxy.latency.ProxyServerLatencyTestResult
import engine.root.coexistence.ActiveNormalVpnSnapshot
import engine.root.coexistence.NormalVpnCoexistence
import engine.root.tuning.RootLowLatencyStatus
import engine.root.tuning.RootLowLatencyTuner
import features.proxy.server.usecase.ProxyServerImportResult
import features.proxy.server.usecase.withImportedProxyServers
import features.settings.usecase.RootBootScriptUseCase
import features.settings.usecase.SwitchRunModeResult
import features.settings.usecase.SwitchRunModeUseCase
import features.subscription.DefaultSubscriptionGroupId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import system.AndroidRootShellGateway
import utils.toTrimmedNonEmptyDistinctList

internal data class VlessRootUiState(
    val isRunning: Boolean,
    val transportMode: RootTransportMode,
    val isRootMode: Boolean,
    val rootAvailable: Boolean?,
    val selectedServer: VlessNodeSummary?,
    val servers: List<VlessNodeSummary>,
    val lowBatteryModeEnabled: Boolean,
    val lowLatencyTcpEnabled: Boolean,
    val lowLatencyTcpStatus: RootLowLatencyStatus,
    val normalVpnCoexistenceEnabled: Boolean,
    val netMergeCoexistenceEnabled: Boolean,
    val normalVpnBypassPackages: List<String>,
    val activeNormalVpn: ActiveNormalVpnSnapshot,
    val appSplitMode: Int,
    val selectedAppKeys: List<String>,
    val lastError: String?,
)

/**
 * UI-agnostic foundational controller for VLESS Root VPN operations.
 * Designed so any UI layer (including Stitch-generated Compose screens) can bind directly
 * to [uiState] and invoke actions without touching Xray, iptables, or asteriskd internals.
 */
internal class VlessRootController(
    context: Context,
    appScope: CoroutineScope,
    private val stateStore: AndroidAppStateStore,
    private val proxyEngine: AndroidProxyEngine,
    private val rootAccess: AndroidRootShellGateway,
    private val rootBootScriptUseCase: RootBootScriptUseCase,
    private val proxyLatencyTester: AndroidProxyLatencyTester,
) {
    private val appContext = context.applicationContext
    private val lowLatencyTuner = RootLowLatencyTuner(appContext)
    private val rootAvailableState = MutableStateFlow<Boolean?>(null)
    private val lowLatencyStatusState = MutableStateFlow(RootLowLatencyStatus())
    private val activeNormalVpnState = MutableStateFlow(NormalVpnCoexistence.detectActiveNormalVpn(appContext))
    private val lastErrorState = MutableStateFlow<String?>(null)
    private val connectedSinceState = MutableStateFlow<Long?>(null)

    /**
     * [SystemClock.elapsedRealtime] when this app process connected, or null while disconnected and when the
     * connection was started elsewhere (boot script, tile, an earlier process), where the time is unknown.
     */
    val connectedSinceElapsedMs: StateFlow<Long?> = connectedSinceState

    init {
        appScope.launch {
            stateStore.state.collect {
                if (!stateStore.state.value.proxyRunning) connectedSinceState.value = null
            }
        }
    }

    val uiState: StateFlow<VlessRootUiState> = combine(
        stateStore.state,
        rootAvailableState,
        lowLatencyStatusState,
        activeNormalVpnState,
        lastErrorState,
    ) { appState, rootAvailable, lowLatencyStatus, activeNormalVpn, lastError ->
        val vlessServers = appState.proxyServers.mapNotNull { serverState ->
            serverState.toVlessNodeSummaryOrNull(appState.selectedProxyServerId)
        }
        val selected = vlessServers.firstOrNull(VlessNodeSummary::isSelected)
        VlessRootUiState(
            isRunning = appState.proxyRunning,
            transportMode = RootTransportMode.fromRunMode(appState.runMode),
            isRootMode = appState.runMode.isRootRunMode(),
            rootAvailable = rootAvailable,
            selectedServer = selected,
            servers = vlessServers,
            lowBatteryModeEnabled = appState.enableRootDeepSleep && !appState.enableTrafficStatsNotification,
            lowLatencyTcpEnabled = appState.enableRootLowLatencyTcp,
            lowLatencyTcpStatus = lowLatencyStatus,
            normalVpnCoexistenceEnabled = appState.enableNormalVpnCoexistence,
            netMergeCoexistenceEnabled = appState.enableNetMergeCoexistence,
            normalVpnBypassPackages = appState.normalVpnBypassPackages,
            activeNormalVpn = activeNormalVpn,
            appSplitMode = appState.proxyAppListMode,
            selectedAppKeys = appState.proxyAppListSelectedApps,
            lastError = lastError,
        )
    }.stateIn(
        scope = appScope,
        started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L),
        initialValue = buildInitialState(),
    )

    private fun buildInitialState(): VlessRootUiState {
        val appState = stateStore.state.value
        val vlessServers = appState.proxyServers.mapNotNull { it.toVlessNodeSummaryOrNull(appState.selectedProxyServerId) }
        return VlessRootUiState(
            isRunning = appState.proxyRunning,
            transportMode = RootTransportMode.fromRunMode(appState.runMode),
            isRootMode = appState.runMode.isRootRunMode(),
            rootAvailable = rootAvailableState.value,
            selectedServer = vlessServers.firstOrNull(VlessNodeSummary::isSelected),
            servers = vlessServers,
            lowBatteryModeEnabled = appState.enableRootDeepSleep && !appState.enableTrafficStatsNotification,
            lowLatencyTcpEnabled = appState.enableRootLowLatencyTcp,
            lowLatencyTcpStatus = lowLatencyStatusState.value,
            normalVpnCoexistenceEnabled = appState.enableNormalVpnCoexistence,
            netMergeCoexistenceEnabled = appState.enableNetMergeCoexistence,
            normalVpnBypassPackages = appState.normalVpnBypassPackages,
            activeNormalVpn = activeNormalVpnState.value,
            appSplitMode = appState.proxyAppListMode,
            selectedAppKeys = appState.proxyAppListSelectedApps,
            lastError = lastErrorState.value,
        )
    }

    /** Asks only while a root mode is chosen, so that VPN mode never opens the root manager's prompt. */
    suspend fun refreshRootStatus() {
        if (stateStore.state.value.runMode.isRootRunMode()) checkRootStatus()
    }

    suspend fun checkRootStatus(): Boolean {
        val granted = rootAccess.hasRootAccess()
        rootAvailableState.value = granted
        return granted
    }

    suspend fun refreshLowLatencyTcpStatus(): RootLowLatencyStatus {
        return lowLatencyTuner.probeCurrent().also { status ->
            lowLatencyStatusState.value = status
        }
    }

    suspend fun setRootLowLatencyTcp(enabled: Boolean): RootLowLatencyStatus {
        val status = if (enabled) {
            lowLatencyTuner.apply()
        } else {
            lowLatencyTuner.restore()
        }
        lowLatencyStatusState.value = status
        stateStore.update { current ->
            val persisted = if (enabled) status.error == null else false
            current.copy(enableRootLowLatencyTcp = persisted)
        }
        return status
    }

    fun refreshNormalVpnStatus(): ActiveNormalVpnSnapshot {
        return NormalVpnCoexistence.detectActiveNormalVpn(appContext).also { snapshot ->
            activeNormalVpnState.value = snapshot
        }
    }

    fun importVlessUri(
        uri: String,
        groupId: Int = DefaultSubscriptionGroupId,
        selectAfterImport: Boolean = true,
    ): Result<VlessNodeSummary> {
        return parseAndValidateVlessUri(uri).map { vless ->
            var importedSummary: VlessNodeSummary? = null
            stateStore.update { current ->
                val importResult = ProxyServerImportResult(
                    urlCount = 1,
                    servers = listOf(vless),
                )
                val updated = current.withImportedProxyServers(importResult, groupId)
                val created = updated.proxyServers.firstOrNull { candidate ->
                    current.proxyServers.none { existing -> existing.id == candidate.id }
                } ?: updated.proxyServers.firstOrNull()
                    ?: return@update current
                val finalState = if (selectAfterImport) {
                    updated.copy(selectedProxyServerId = created.id)
                } else {
                    updated
                }
                importedSummary = created.toVlessNodeSummaryOrNull(finalState.selectedProxyServerId)
                finalState
            }
            val summary = importedSummary
                ?: return Result.failure(IllegalStateException("Imported node could not be saved"))
            lastErrorState.value = null
            summary
        }.onFailure { error ->
            lastErrorState.value = error.message
        }
    }

    suspend fun selectServer(
        serverId: Int,
        requestVpnPermission: VpnPermissionRequester = DenyVpnPermission,
    ): ProxyServiceResult {
        var targetServer: ProxyServerState? = null
        stateStore.update { current ->
            val candidate = current.proxyServers.firstOrNull { it.id == serverId } ?: return@update current
            targetServer = candidate
            current.copy(selectedProxyServerId = serverId)
        }
        val selected = targetServer ?: return ProxyServiceResult.MissingServer
        val currentState = stateStore.state.value
        if (!currentState.proxyRunning) {
            return ProxyServiceResult.Success(proxyRunning = false, appState = currentState)
        }
        return applyServiceResult(
            ProxyServiceUseCase(proxyEngine, requestVpnPermission)
                .applyConfiguration(currentState, selected),
        )
    }

    suspend fun deleteServer(serverId: Int): Result<Boolean> {
        val currentState = stateStore.state.value
        val target = currentState.proxyServers.firstOrNull { it.id == serverId }
            ?: return Result.failure(IllegalArgumentException("Server config not found"))
        val wasRunningTarget = currentState.proxyRunning && currentState.selectedProxyServerId == target.id
        if (wasRunningTarget) {
            val stopResult = disconnect()
            if (stopResult is ProxyServiceResult.Failed) {
                return Result.failure(stopResult.error)
            }
        }
        stateStore.update { current ->
            val remaining = current.proxyServers.filterNot { it.id == serverId }
            val nextSelectedId = when {
                current.selectedProxyServerId != serverId -> current.selectedProxyServerId
                else -> remaining.firstOrNull()?.id ?: 0
            }
            current.copy(
                proxyServers = remaining,
                selectedProxyServerId = nextSelectedId,
            )
        }
        lastErrorState.value = null
        return Result.success(wasRunningTarget)
    }

    suspend fun connect(
        requestVpnPermission: VpnPermissionRequester = DenyVpnPermission,
    ): ProxyServiceResult {
        refreshNormalVpnStatus()
        val state = stateStore.state.value
        val server = state.selectedVlessOrAnyServer() ?: return ProxyServiceResult.MissingServer
        val result = applyServiceResult(
            ProxyServiceUseCase(proxyEngine, requestVpnPermission).start(state, server),
        )
        applyLowLatencyIfEnabled(state, result)
        return result
    }

    suspend fun disconnect(): ProxyServiceResult {
        val state = stateStore.state.value
        return applyServiceResult(
            ProxyServiceUseCase(proxyEngine).stop(state.runMode),
        )
    }

    suspend fun toggle(
        requestVpnPermission: VpnPermissionRequester = DenyVpnPermission,
    ): ProxyServiceResult {
        refreshNormalVpnStatus()
        val state = stateStore.state.value
        val server = state.selectedVlessOrAnyServer()
        val result = applyServiceResult(
            ProxyServiceUseCase(proxyEngine, requestVpnPermission).toggle(state, server),
        )
        applyLowLatencyIfEnabled(state, result)
        return result
    }

    suspend fun restart(
        requestVpnPermission: VpnPermissionRequester = DenyVpnPermission,
    ): ProxyServiceResult {
        refreshNormalVpnStatus()
        val state = stateStore.state.value
        val server = state.selectedVlessOrAnyServer() ?: return ProxyServiceResult.MissingServer
        val result = applyServiceResult(
            ProxyServiceUseCase(proxyEngine, requestVpnPermission).restart(state, server),
        )
        applyLowLatencyIfEnabled(state, result)
        return result
    }

    private suspend fun applyLowLatencyIfEnabled(state: AppState, result: ProxyServiceResult) {
        if (result is ProxyServiceResult.Success &&
            result.proxyRunning &&
            state.runMode.isRootRunMode() &&
            state.enableRootLowLatencyTcp
        ) {
            lowLatencyStatusState.value = lowLatencyTuner.apply()
        }
    }

    suspend fun switchRootMode(mode: RootTransportMode): SwitchRunModeResult {
        val currentState = stateStore.state.value
        val useCase = SwitchRunModeUseCase(
            context = appContext,
            proxyEngine = proxyEngine,
            rootAccess = rootAccess,
            rootBootScriptUseCase = rootBootScriptUseCase,
        )
        val result = useCase.switchRunMode(currentState, mode.runMode)
        when (result) {
            is SwitchRunModeResult.Success -> {
                stateStore.update { state ->
                    state.copy(
                        runMode = result.runMode,
                        proxyRunning = result.proxyRunning,
                        enableRootBootScript = state.enableRootBootScript && result.runMode.isRootRunMode(),
                    )
                }
                if (result.runMode != RunModeVpnService) {
                    rootAvailableState.value = true
                }
                lastErrorState.value = null
            }

            is SwitchRunModeResult.RootUnavailable -> {
                rootAvailableState.value = false
                stateStore.update { state -> state.copy(proxyRunning = result.proxyRunning) }
            }

            is SwitchRunModeResult.StopFailed -> {
                lastErrorState.value = result.error.message
            }
        }
        return result
    }

    fun setLowBatteryMode(enabled: Boolean) {
        stateStore.update { current ->
            current.copy(
                enableRootDeepSleep = enabled,
                enableTrafficStatsNotification = if (enabled) false else current.enableTrafficStatsNotification,
                enableAccessLog = if (enabled) false else current.enableAccessLog,
                coreLogLevel = if (enabled) 4 else current.coreLogLevel,
            )
        }
    }

    fun setNormalVpnCoexistence(enabled: Boolean) {
        refreshNormalVpnStatus()
        stateStore.update { current ->
            current.copy(enableNormalVpnCoexistence = enabled)
        }
    }

    fun setNetMergeCoexistence(enabled: Boolean) {
        refreshNormalVpnStatus()
        stateStore.update { current ->
            current.copy(enableNetMergeCoexistence = enabled)
        }
    }

    fun setNormalVpnBypassPackages(packages: List<String>) {
        stateStore.update { current ->
            current.copy(normalVpnBypassPackages = packages.toTrimmedNonEmptyDistinctList())
        }
    }

    fun setAppSplitPolicy(mode: Int, selectedAppKeys: List<String>) {
        val normalizedMode = when (mode) {
            ProxyAppListModeBlacklist,
            ProxyAppListModeWhitelist,
            ProxyAppListModeGlobal -> mode
            else -> ProxyAppListModeGlobal
        }
        stateStore.update { current ->
            current.copy(
                proxyAppListMode = normalizedMode,
                proxyAppListSelectedApps = selectedAppKeys.toTrimmedNonEmptyDistinctList(),
            )
        }
    }

    fun toggleAppSplitKey(mode: Int, appKey: String, checked: Boolean) {
        val normalizedMode = when (mode) {
            ProxyAppListModeBlacklist,
            ProxyAppListModeWhitelist,
            ProxyAppListModeGlobal -> mode
            else -> ProxyAppListModeGlobal
        }
        stateStore.update { current ->
            val updated = if (checked) {
                (current.proxyAppListSelectedApps + appKey).toTrimmedNonEmptyDistinctList()
            } else {
                current.proxyAppListSelectedApps.filterNot { it == appKey }
            }
            current.copy(
                proxyAppListMode = normalizedMode,
                proxyAppListSelectedApps = updated,
            )
        }
    }

    fun applyLowBatteryFullSpeedPreset(fullSpeedGlobalRouting: Boolean = true) {
        refreshNormalVpnStatus()
        stateStore.update { current ->
            current.withRootVlessLowBatteryProfile(
                coexistWithNormalVpn = true,
                fullSpeedGlobalRouting = fullSpeedGlobalRouting,
            )
        }
    }

    suspend fun testLatency(
        serverId: Int,
        mode: ProxyServerLatencyTestMode = ProxyServerLatencyTestMode.RealConnection,
    ): ProxyServerLatencyTestResult {
        val state = stateStore.state.value
        val server = state.proxyServers.firstOrNull { it.id == serverId }
            ?: return ProxyServerLatencyTestResult.Failed
        val result = proxyLatencyTester.test(state, server, mode)
        val latencyText = when (result) {
            is ProxyServerLatencyTestResult.Success -> "${result.elapsedMillis} ms"
            ProxyServerLatencyTestResult.Failed -> "Failed"
            ProxyServerLatencyTestResult.Unsupported -> "Unsupported"
        }
        stateStore.update { current ->
            current.copy(
                proxyServers = current.proxyServers.map { existing ->
                    if (existing.id == serverId) existing.copy(latency = latencyText) else existing
                },
            )
        }
        return result
    }

    private fun AppState.selectedVlessOrAnyServer(): ProxyServerState? {
        return proxyServers.firstOrNull { it.id == selectedProxyServerId }
            ?: proxyServers.firstOrNull()
    }

    private fun applyServiceResult(result: ProxyServiceResult): ProxyServiceResult {
        when (result) {
            is ProxyServiceResult.Success -> {
                lastErrorState.value = null
                val wasRunning = stateStore.state.value.proxyRunning
                stateStore.update { current ->
                    current.copy(
                        proxyRunning = result.proxyRunning,
                        localProxyPort = result.appState?.localProxyPort ?: current.localProxyPort,
                    )
                }
                if (result.proxyRunning && !wasRunning) {
                    connectedSinceState.value = SystemClock.elapsedRealtime()
                }
            }

            ProxyServiceResult.MissingServer -> {
                lastErrorState.value = "No VLESS server selected"
            }

            is ProxyServiceResult.Failed -> {
                lastErrorState.value = result.error.message ?: result.error.javaClass.simpleName
            }
        }
        return result
    }
}
