// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.root.tuning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RootLowLatencyTunerTest {
    @Test
    fun sysctlAllowlist_mapsOnlyKnownKeysAndRejectsInjection() {
        assertEquals(
            "/proc/sys/net/ipv4/tcp_congestion_control",
            RootLowLatencyProfile.sysctlKeyToProcPath("net.ipv4.tcp_congestion_control"),
        )
        assertNull(RootLowLatencyProfile.sysctlKeyToProcPath("net.ipv4.ip_forward"))
        assertNull(RootLowLatencyProfile.sysctlKeyToProcPath("../etc/passwd"))

        assertTrue(RootLowLatencyProfile.isSafeSysctlValue("4096 131072 16777216"))
        assertTrue(RootLowLatencyProfile.isSafeSysctlValue("bbr"))
        assertFalse(RootLowLatencyProfile.isSafeSysctlValue("bbr; rm -rf /"))
        assertFalse(RootLowLatencyProfile.isSafeSysctlValue(""))
    }

    @Test
    fun hasBbrInAvailableList_matchesExactToken() {
        assertTrue(RootLowLatencyProfile.hasBbrInAvailableList("cubic reno bbr"))
        assertTrue(RootLowLatencyProfile.hasBbrInAvailableList("bbr"))
        assertFalse(RootLowLatencyProfile.hasBbrInAvailableList("cubic reno bbr2"))
        assertFalse(RootLowLatencyProfile.hasBbrInAvailableList("cubic reno"))
    }

    @Test
    fun backupRoundTrip_preservesAllowedSafeEntriesAndDropsUnsafeLines() {
        val formatted = RootLowLatencyProfile.formatBackupKv(
            linkedMapOf(
                "net.ipv4.tcp_congestion_control" to "cubic",
                "net.ipv4.tcp_rmem" to "4096 87380 6291456",
                "bad.key" to "1",
                "net.ipv4.tcp_fastopen" to "1; reboot",
            ),
        )
        val parsed = RootLowLatencyProfile.parseBackupKv(formatted)
        assertEquals(
            mapOf(
                "net.ipv4.tcp_congestion_control" to "cubic",
                "net.ipv4.tcp_rmem" to "4096 87380 6291456",
            ),
            parsed,
        )
    }

    @Test
    fun isLive_detectsValuesResetByReboot() {
        val tuned = RootLowLatencyProfile.Entries.associate { entry ->
            RootLowLatencyProfile.sysctlKeyToProcPath(entry.key) to entry.value
        }
        assertTrue(RootLowLatencyProfile.isLive { path -> tuned.getValue(path) + "\n" })
        val slowStart = "/proc/sys/net/ipv4/tcp_slow_start_after_idle"
        assertFalse(RootLowLatencyProfile.isLive { path -> if (path == slowStart) "1" else tuned.getValue(path) })
        assertFalse(RootLowLatencyProfile.isLive { "" })
    }
}
