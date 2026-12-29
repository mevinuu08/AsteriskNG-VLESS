// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.root.coexistence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NormalVpnCoexistenceTest {
    @Test
    fun mergeIgnoredInterfaces_addsTunWildcard_whenCoexistenceEnabled() {
        val merged = NormalVpnCoexistence.mergeIgnoredInterfaces(
            configuredIgnoredInterfaces = listOf("wlan0"),
            coexistenceEnabled = true,
            detectedTunnelInterfaces = listOf("tun0", "ppp0"),
        )

        assertEquals(listOf("tun+", "ppp0", "wlan0"), merged)
    }

    @Test
    fun mergeIgnoredInterfaces_excludesOwnAsteriskInterface() {
        val merged = NormalVpnCoexistence.mergeIgnoredInterfaces(
            configuredIgnoredInterfaces = emptyList(),
            coexistenceEnabled = true,
            detectedTunnelInterfaces = listOf("asterisk0", "tun0"),
        )

        assertEquals(listOf("tun+"), merged)
        assertFalse("asterisk0" in merged)
    }

    @Test
    fun mergeIgnoredInterfaces_doesNotInjectTunWildcard_whenCoexistenceDisabled() {
        val merged = NormalVpnCoexistence.mergeIgnoredInterfaces(
            configuredIgnoredInterfaces = listOf("rmnet_data0"),
            coexistenceEnabled = false,
            detectedTunnelInterfaces = listOf("tun0"),
        )

        assertEquals(listOf("rmnet_data0"), merged)
    }

    @Test
    fun resolveBypassUidsWithLookup_keepsOwnUidAndResolvedVpnPackagesSorted() {
        val uids = NormalVpnCoexistence.resolveBypassUidsWithLookup(
            ownUid = 10250,
            bypassPackages = listOf("ch.protonvpn.android", "com.wireguard.android", "missing.pkg"),
            resolvePackageUid = { pkg ->
                when (pkg) {
                    "ch.protonvpn.android" -> 10310
                    "com.wireguard.android" -> 10180
                    else -> null
                }
            },
        )

        assertEquals(listOf(10180, 10250, 10310), uids)
        assertTrue(10250 in uids)
    }

    @Test
    fun effectiveBypassPackages_includesNetMergeOnlyWhenTheUserTurnedItOn() {
        val chosen = listOf("com.wireguard.android")

        assertEquals(chosen, NormalVpnCoexistence.effectiveBypassPackages(chosen, leaveNetMergeAlone = false))
        assertEquals(
            chosen + NormalVpnCoexistence.NetMergePackageName,
            NormalVpnCoexistence.effectiveBypassPackages(chosen, leaveNetMergeAlone = true),
        )
    }
}
