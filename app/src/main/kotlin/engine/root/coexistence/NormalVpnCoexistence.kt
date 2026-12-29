// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.root.coexistence

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Process
import features.settings.sheets.isIgnoredInterfaceSelector
import features.settings.sheets.sanitizeIgnoredInterfaceSelectors
import system.getApplicationInfoCompat
import system.toAndroidAppId
import system.toAndroidUserId
import java.net.NetworkInterface

internal data class ActiveNormalVpnSnapshot(
    val hasActiveNormalVpn: Boolean,
    val interfaceNames: List<String>,
    val netMergeInstalled: Boolean = false,
)

internal object NormalVpnCoexistence {
    const val NetMergePackageName: String = "org.netmerge.android"
    val DefaultTunnelInterfaceSelectors: List<String> = listOf("tun+")
    private val OwnVirtualInterfaces: Set<String> = setOf("asterisk0")

    fun isNetMergeInstalled(context: Context): Boolean {
        return runCatching {
            context.packageManager.getApplicationInfoCompat(NetMergePackageName)
            true
        }.getOrDefault(false)
    }

    fun detectActiveNormalVpn(
        context: Context,
        ownVirtualInterfaces: Set<String> = OwnVirtualInterfaces,
    ): ActiveNormalVpnSnapshot {
        val detected = linkedSetOf<String>()
        val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
        if (connectivityManager != null) {
            @Suppress("DEPRECATION")
            connectivityManager.allNetworks.forEach { network ->
                val capabilities = runCatching {
                    connectivityManager.getNetworkCapabilities(network)
                }.getOrNull() ?: return@forEach
                if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@forEach
                val iface = runCatching {
                    connectivityManager.getLinkProperties(network)?.interfaceName
                }.getOrNull()?.trim().orEmpty()
                if (iface.isNotEmpty() && iface !in ownVirtualInterfaces && isIgnoredInterfaceSelector(iface)) {
                    detected.add(iface)
                }
            }
        }

        // Fallback interface scan covers legacy or rootless TUNs that have not updated LinkProperties yet.
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                val name = iface.name?.trim().orEmpty()
                if (name.startsWith("tun") &&
                    name !in ownVirtualInterfaces &&
                    runCatching { iface.isUp }.getOrDefault(false) &&
                    isIgnoredInterfaceSelector(name)
                ) {
                    detected.add(name)
                }
            }
        } catch (_: Throwable) {
            // Best-effort fallback only.
        }

        val ordered = detected.toList()
        return ActiveNormalVpnSnapshot(
            hasActiveNormalVpn = ordered.isNotEmpty(),
            interfaceNames = ordered,
            netMergeInstalled = isNetMergeInstalled(context),
        )
    }

    fun mergeIgnoredInterfaces(
        configuredIgnoredInterfaces: List<String>,
        coexistenceEnabled: Boolean,
        detectedTunnelInterfaces: List<String>,
    ): List<String> {
        val base = configuredIgnoredInterfaces
            .map(String::trim)
            .filter(::isIgnoredInterfaceSelector)
        if (!coexistenceEnabled) {
            return base.sanitizeIgnoredInterfaceSelectors()
        }
        val extraFromDetection = detectedTunnelInterfaces
            .map(String::trim)
            .filter { iface ->
                isIgnoredInterfaceSelector(iface) &&
                    iface !in OwnVirtualInterfaces &&
                    !iface.startsWith("tun")
            }
        return (DefaultTunnelInterfaceSelectors + extraFromDetection + base)
            .sanitizeIgnoredInterfaceSelectors()
    }

    fun resolveBypassUids(
        context: Context,
        coexistenceEnabled: Boolean,
        bypassPackages: List<String>,
        ownUid: Int = Process.myUid(),
        leaveNetMergeAlone: Boolean = false,
    ): List<Int> {
        if (!coexistenceEnabled) {
            return listOf(ownUid)
        }
        val effectivePackages = effectiveBypassPackages(bypassPackages, leaveNetMergeAlone)
        if (effectivePackages.isEmpty()) {
            return listOf(ownUid)
        }
        val userId = ownUid.toAndroidUserId()
        return resolveBypassUidsWithLookup(
            ownUid = ownUid,
            bypassPackages = effectivePackages,
            resolvePackageUid = { packageName ->
                runCatching {
                    val appId = context.packageManager
                        .getApplicationInfoCompat(packageName.trim())
                        .uid
                        .toAndroidAppId()
                    userId * system.ANDROID_USER_UID_RANGE + appId
                }.getOrNull()
            },
        )
    }

    /** Only packages the user chose may skip the tunnel. */
    internal fun effectiveBypassPackages(
        bypassPackages: List<String>,
        leaveNetMergeAlone: Boolean,
    ): List<String> = if (leaveNetMergeAlone) {
        (bypassPackages + NetMergePackageName).distinct()
    } else {
        bypassPackages
    }

    internal fun resolveBypassUidsWithLookup(
        ownUid: Int,
        bypassPackages: List<String>,
        resolvePackageUid: (String) -> Int?,
    ): List<Int> {
        val uids = linkedSetOf(ownUid)
        bypassPackages
            .asSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .mapNotNull(resolvePackageUid)
            .filter { it > 0 }
            .forEach(uids::add)
        return uids.sorted()
    }
}
