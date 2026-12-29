// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.proxy

import app.AppState
import app.modes.RunModeVpnService
import app.modes.usesRootSocksBridge
import engine.network.toPortOrNull

internal const val FlowMetadataInboundTag = "asterisk-bridge"
internal const val DefaultRootSocks5Port = 65534
private const val VpnFlowMetadataPort = 65530
internal const val FlowMetadataUsername = "__asterisk_flow_v1"

internal fun AppState.flowMetadataPort(runMode: Int = this.runMode): Int? = when {
    runMode.usesRootSocksBridge() -> socks5ProxyPort.toPortOrNull() ?: DefaultRootSocks5Port
    runMode == RunModeVpnService && enableVpnHevTun -> VpnFlowMetadataPort
    else -> null
}
