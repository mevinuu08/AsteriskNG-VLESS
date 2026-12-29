// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MonthlyDataUsageStoreTest {
    @Test
    fun parseProcNetDevCountersExcludesVpnClatLoopbackAndIms() {
        val sample = """
            Inter-|   Receive                                                |  Transmit
             face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed
                lo: 5000000 100 0 0 0 0 0 0 5000000 100 0 0 0 0 0 0
              tun0: 9000000 100 0 0 0 0 0 0 4000000 100 0 0 0 0 0 0
            v4-rmnet_data0: 8000000 100 0 0 0 0 0 0 2000000 100 0 0 0 0 0 0
            rmnet_ims00: 100000 10 0 0 0 0 0 0 50000 10 0 0 0 0 0 0
            rmnet_data0: 1000 10 0 0 0 0 0 0 200 5 0 0 0 0 0 0
             wlan0: 3000 20 0 0 0 0 0 0 500 8 0 0 0 0 0 0
        """.trimIndent()

        val counters = MonthlyDataUsageStore.parseProcNetDevCounters(sample)
        assertNotNull(counters)
        assertEquals(1000L, counters!!.mobileRx)
        assertEquals(200L, counters.mobileTx)
        assertEquals(3000L, counters.wifiRx)
        assertEquals(500L, counters.wifiTx)
    }

    @Test
    fun accumulateDeltaHandlesBaselineNormalGrowthRebootAndMonthRollover() {
        val baseline = MonthlyDataUsageStore.accumulateDelta(
            previous = MonthlyDataUsageSnapshot(yearMonth = "2026-12"),
            current = ProcNetDevCounters(mobileRx = 1000, mobileTx = 500, wifiRx = 2000, wifiTx = 1000),
            yearMonth = "2026-12",
            nowMs = 1L,
        )
        assertEquals(0L, baseline.totalBytes)

        val grown = MonthlyDataUsageStore.accumulateDelta(
            previous = baseline,
            current = ProcNetDevCounters(mobileRx = 1500, mobileTx = 700, wifiRx = 2600, wifiTx = 1100),
            yearMonth = "2026-12",
            nowMs = 2L,
        )
        assertEquals(500L, grown.mobileRxBytes)
        assertEquals(200L, grown.mobileTxBytes)
        assertEquals(600L, grown.wifiRxBytes)
        assertEquals(100L, grown.wifiTxBytes)
        assertEquals(1400L, grown.totalBytes)

        // Simulated reboot: counters drop below previous baseline.
        val afterReboot = MonthlyDataUsageStore.accumulateDelta(
            previous = grown,
            current = ProcNetDevCounters(mobileRx = 300, mobileTx = 100, wifiRx = 400, wifiTx = 50),
            yearMonth = "2026-12",
            nowMs = 3L,
        )
        assertEquals(800L, afterReboot.mobileRxBytes)
        assertEquals(300L, afterReboot.mobileTxBytes)
        assertEquals(1000L, afterReboot.wifiRxBytes)
        assertEquals(150L, afterReboot.wifiTxBytes)

        // New month rollover resets accumulated usage and captures new baseline.
        val rolled = MonthlyDataUsageStore.accumulateDelta(
            previous = afterReboot,
            current = ProcNetDevCounters(mobileRx = 900, mobileTx = 200, wifiRx = 800, wifiTx = 100),
            yearMonth = "2027-01",
            nowMs = 4L,
        )
        assertEquals("2027-01", rolled.yearMonth)
        assertEquals(0L, rolled.totalBytes)
        assertEquals(900L, rolled.lastCounterMobileRx)
    }

    @Test
    fun formatHelpersProduceReadableLabels() {
        assertEquals("DEC 2026", MonthlyDataUsageStore.formatMonthLabel("2026-12"))
        assertEquals("1.50 GB", MonthlyDataUsageStore.formatBytes((1.5 * 1024 * 1024 * 1024).toLong()))
        assertEquals("12.0 MB", MonthlyDataUsageStore.formatBytes(12L * 1024L * 1024L))
    }

    @Test
    fun trafficStatsCountersReadLikeProcNetDevAndSkipTheTunnel() {
        val rx = mapOf("lo" to 9L, "tun0" to 90L, "wlan0" to 3000L, "rmnet_data0" to 1000L, "rmnet_data1" to -1L)
        val text = PhysicalThroughputSampler.formatInterfaceCounters(rx.keys.toList(), rx::getValue) { rx.getValue(it) / 10 }

        assertEquals(ProcNetDevCounters(1000, 100, 3000, 300), MonthlyDataUsageStore.parseProcNetDevCounters(text!!))
        assertEquals(4000L, PhysicalThroughputSampler.parseProcNetDevRxBytes(text))
        assertNull(PhysicalThroughputSampler.formatInterfaceCounters(listOf("wlan0"), { -1L }, { -1L }))
    }

    @Test
    fun changingTheCounterSourceAddsNoTraffic() {
        val before = MonthlyDataUsageSnapshot(
            yearMonth = "2026-12",
            wifiRxBytes = 50,
            lastCounterMobileRx = 0,
            lastCounterMobileTx = 0,
            lastCounterWifiRx = 9000,
            lastCounterWifiTx = 0,
        )
        val rebased = with(MonthlyDataUsageStore) { before.withoutBaseline() }
        val next = MonthlyDataUsageStore.accumulateDelta(rebased, ProcNetDevCounters(wifiRx = 8900), "2026-12", 1L)

        assertEquals(50L, next.wifiRxBytes)
        assertEquals(8900L, next.lastCounterWifiRx)
    }
}
