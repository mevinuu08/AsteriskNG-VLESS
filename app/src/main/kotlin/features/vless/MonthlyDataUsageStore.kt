// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless

import android.content.Context
import android.content.SharedPreferences
import com.topjohnwu.superuser.Shell
import java.io.File
import java.util.Calendar
import java.util.Locale

internal data class ProcNetDevCounters(
    val mobileRx: Long = 0L,
    val mobileTx: Long = 0L,
    val wifiRx: Long = 0L,
    val wifiTx: Long = 0L,
)

internal data class MonthlyDataUsageSnapshot(
    val yearMonth: String,
    val mobileRxBytes: Long = 0L,
    val mobileTxBytes: Long = 0L,
    val wifiRxBytes: Long = 0L,
    val wifiTxBytes: Long = 0L,
    val lastCounterMobileRx: Long = -1L,
    val lastCounterMobileTx: Long = -1L,
    val lastCounterWifiRx: Long = -1L,
    val lastCounterWifiTx: Long = -1L,
    val updatedAtEpochMs: Long = 0L,
) {
    val totalRxBytes: Long get() = mobileRxBytes + wifiRxBytes
    val totalTxBytes: Long get() = mobileTxBytes + wifiTxBytes
    val totalBytes: Long get() = totalRxBytes + totalTxBytes
    val mobileTotalBytes: Long get() = mobileRxBytes + mobileTxBytes
    val wifiTotalBytes: Long get() = wifiRxBytes + wifiTxBytes
}

/**
 * Tracks monthly physical WAN data usage (RX + TX) without double-counting VPN `tun*`
 * or 464XLAT `v4-*` virtual interfaces. Performs zero background polling — sampled
 * only when the Home screen starts or refreshes while visible.
 */
internal object MonthlyDataUsageStore {
    private const val PrefsName = "asterisk_monthly_data_usage"
    private const val KeyYearMonth = "year_month"
    private const val KeyMobileRx = "mobile_rx"
    private const val KeyMobileTx = "mobile_tx"
    private const val KeyWifiRx = "wifi_rx"
    private const val KeyWifiTx = "wifi_tx"
    private const val KeyLastMobileRx = "last_mobile_rx"
    private const val KeyLastMobileTx = "last_mobile_tx"
    private const val KeyLastWifiRx = "last_wifi_rx"
    private const val KeyLastWifiTx = "last_wifi_tx"
    private const val KeyUpdatedAt = "updated_at_ms"
    private const val KeySource = "counter_source"

    private val MobilePrefixes = listOf("rmnet", "ccmni", "pdp", "seth", "wwan")
    private val WifiPrefixes = listOf("wlan", "eth")

    fun currentYearMonth(nowMs: Long = System.currentTimeMillis()): String {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        return String.format(Locale.US, "%04d-%02d", year, month)
    }

    fun formatMonthLabel(yearMonth: String): String {
        val parts = yearMonth.split('-')
        val year = parts.getOrNull(0) ?: return yearMonth
        val month = parts.getOrNull(1)?.toIntOrNull() ?: return yearMonth
        val names = arrayOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
        val name = names.getOrNull(month - 1) ?: return yearMonth
        return "$name $year"
    }

    fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L).toDouble()
        return when {
            b >= 1024.0 * 1024.0 * 1024.0 -> String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
            b >= 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0))
            b >= 1024.0 -> String.format(Locale.US, "%.0f KB", b / 1024.0)
            else -> "${bytes.coerceAtLeast(0L)} B"
        }
    }

    /**
     * Parses `/proc/net/dev` RX (column 0) and TX (column 8) strictly across physical
     * mobile and Wi-Fi/Ethernet interfaces, reusing [PhysicalThroughputSampler]'s exclusion rules.
     */
    fun parseProcNetDevCounters(procNetDevText: String): ProcNetDevCounters? {
        var mobileRx = 0L
        var mobileTx = 0L
        var wifiRx = 0L
        var wifiTx = 0L
        var matched = false

        procNetDevText.lineSequence().forEach { line ->
            val colon = line.indexOf(':')
            if (colon <= 0) return@forEach
            val iface = line.substring(0, colon).trim().lowercase(Locale.US)
            if (!PhysicalThroughputSampler.isPhysicalWanInterface(iface)) return@forEach
            val fields = line.substring(colon + 1).trim().split(Regex("\\s+"))
            if (fields.size < 9) return@forEach
            val rx = fields[0].toLongOrNull()?.coerceAtLeast(0L) ?: return@forEach
            val tx = fields[8].toLongOrNull()?.coerceAtLeast(0L) ?: return@forEach
            when {
                MobilePrefixes.any { iface.startsWith(it) } -> {
                    mobileRx += rx
                    mobileTx += tx
                    matched = true
                }
                WifiPrefixes.any { iface.startsWith(it) } -> {
                    wifiRx += rx
                    wifiTx += tx
                    matched = true
                }
            }
        }
        return if (matched) ProcNetDevCounters(mobileRx, mobileTx, wifiRx, wifiTx) else null
    }

    /**
     * Computes the next monthly snapshot from new monotonic `/proc/net/dev` counters.
     * - Rolls over cleanly when `yearMonth` changes (keeps current counters as new baseline).
     * - Handles device reboot cleanly (when `current < last`, treats `current` as the delta).
     */
    fun accumulateDelta(
        previous: MonthlyDataUsageSnapshot,
        current: ProcNetDevCounters,
        yearMonth: String,
        nowMs: Long,
    ): MonthlyDataUsageSnapshot {
        if (previous.yearMonth != yearMonth) {
            return MonthlyDataUsageSnapshot(
                yearMonth = yearMonth,
                mobileRxBytes = 0L,
                mobileTxBytes = 0L,
                wifiRxBytes = 0L,
                wifiTxBytes = 0L,
                lastCounterMobileRx = current.mobileRx,
                lastCounterMobileTx = current.mobileTx,
                lastCounterWifiRx = current.wifiRx,
                lastCounterWifiTx = current.wifiTx,
                updatedAtEpochMs = nowMs,
            )
        }

        val dMobileRx = positiveDelta(previous.lastCounterMobileRx, current.mobileRx)
        val dMobileTx = positiveDelta(previous.lastCounterMobileTx, current.mobileTx)
        val dWifiRx = positiveDelta(previous.lastCounterWifiRx, current.wifiRx)
        val dWifiTx = positiveDelta(previous.lastCounterWifiTx, current.wifiTx)

        return previous.copy(
            mobileRxBytes = previous.mobileRxBytes + dMobileRx,
            mobileTxBytes = previous.mobileTxBytes + dMobileTx,
            wifiRxBytes = previous.wifiRxBytes + dWifiRx,
            wifiTxBytes = previous.wifiTxBytes + dWifiTx,
            lastCounterMobileRx = current.mobileRx,
            lastCounterMobileTx = current.mobileTx,
            lastCounterWifiRx = current.wifiRx,
            lastCounterWifiTx = current.wifiTx,
            updatedAtEpochMs = nowMs,
        )
    }

    private fun positiveDelta(last: Long, current: Long): Long {
        if (last < 0L) return 0L // First baseline sample only.
        return if (current >= last) current - last else current // Reboot reset handling.
    }

    private fun prefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PrefsName, Context.MODE_PRIVATE)
    }

    fun load(context: Context, yearMonth: String = currentYearMonth()): MonthlyDataUsageSnapshot {
        val p = prefs(context)
        val storedMonth = p.getString(KeyYearMonth, yearMonth).orEmpty()
        if (storedMonth != yearMonth) {
            return MonthlyDataUsageSnapshot(yearMonth = yearMonth)
        }
        return MonthlyDataUsageSnapshot(
            yearMonth = storedMonth,
            mobileRxBytes = p.getLong(KeyMobileRx, 0L).coerceAtLeast(0L),
            mobileTxBytes = p.getLong(KeyMobileTx, 0L).coerceAtLeast(0L),
            wifiRxBytes = p.getLong(KeyWifiRx, 0L).coerceAtLeast(0L),
            wifiTxBytes = p.getLong(KeyWifiTx, 0L).coerceAtLeast(0L),
            lastCounterMobileRx = p.getLong(KeyLastMobileRx, -1L),
            lastCounterMobileTx = p.getLong(KeyLastMobileTx, -1L),
            lastCounterWifiRx = p.getLong(KeyLastWifiRx, -1L),
            lastCounterWifiTx = p.getLong(KeyLastWifiTx, -1L),
            updatedAtEpochMs = p.getLong(KeyUpdatedAt, 0L),
        )
    }

    private fun save(context: Context, snapshot: MonthlyDataUsageSnapshot, source: String?) {
        prefs(context).edit()
            .putString(KeyYearMonth, snapshot.yearMonth)
            .putLong(KeyMobileRx, snapshot.mobileRxBytes)
            .putLong(KeyMobileTx, snapshot.mobileTxBytes)
            .putLong(KeyWifiRx, snapshot.wifiRxBytes)
            .putLong(KeyWifiTx, snapshot.wifiTxBytes)
            .putLong(KeyLastMobileRx, snapshot.lastCounterMobileRx)
            .putLong(KeyLastMobileTx, snapshot.lastCounterMobileTx)
            .putLong(KeyLastWifiRx, snapshot.lastCounterWifiRx)
            .putLong(KeyLastWifiTx, snapshot.lastCounterWifiTx)
            .putLong(KeyUpdatedAt, snapshot.updatedAtEpochMs)
            .putString(KeySource, source)
            .apply()
    }

    @Synchronized
    fun sampleAndPersist(context: Context, allowRootFallback: Boolean = true): MonthlyDataUsageSnapshot {
        val now = System.currentTimeMillis()
        val ym = currentYearMonth(now)
        val previous = load(context, ym)
        val reading = readCounters(allowRootFallback) ?: return previous
        // Two sources don't count exactly alike, so a difference between them isn't traffic.
        val sameSource = prefs(context).getString(KeySource, null) == reading.source
        val next = accumulateDelta(if (sameSource) previous else previous.withoutBaseline(), reading.counters, ym, now)
        save(context, next, reading.source)
        return next
    }

    @Synchronized
    fun resetCurrentMonth(context: Context, allowRootFallback: Boolean = true): MonthlyDataUsageSnapshot {
        val now = System.currentTimeMillis()
        val ym = currentYearMonth(now)
        val reading = readCounters(allowRootFallback)
        val counters = reading?.counters
        val fresh = MonthlyDataUsageSnapshot(
            yearMonth = ym,
            lastCounterMobileRx = counters?.mobileRx ?: -1L,
            lastCounterMobileTx = counters?.mobileTx ?: -1L,
            lastCounterWifiRx = counters?.wifiRx ?: -1L,
            lastCounterWifiTx = counters?.wifiTx ?: -1L,
            updatedAtEpochMs = now,
        )
        save(context, fresh, reading?.source)
        return fresh
    }

    internal fun MonthlyDataUsageSnapshot.withoutBaseline(): MonthlyDataUsageSnapshot = copy(
        lastCounterMobileRx = -1L,
        lastCounterMobileTx = -1L,
        lastCounterWifiRx = -1L,
        lastCounterWifiTx = -1L,
    )

    private class Reading(val source: String, val counters: ProcNetDevCounters)

    private fun readCounters(allowRootFallback: Boolean): Reading? {
        fun reading(source: String, text: String?): Reading? =
            text?.let(::parseProcNetDevCounters)?.let { Reading(source, it) }
        return reading("proc", readProcNetDevDirect())
            ?: reading("stats", PhysicalThroughputSampler.readTrafficStatsCounters())
            ?: if (allowRootFallback) reading("root", readProcNetDevViaRoot()) else null
    }

    private fun readProcNetDevDirect(): String? = runCatching {
        val f = File("/proc/net/dev")
        if (f.canRead()) f.readText() else null
    }.getOrNull()

    private fun readProcNetDevViaRoot(): String? {
        return runCatching {
            val shell = Shell.getCachedShell() ?: return@runCatching null
            if (!shell.isRoot) return@runCatching null
            val res = shell.newJob().add("cat /proc/net/dev").exec()
            if (res.isSuccess) res.out.joinToString("\n") else null
        }.getOrNull()
    }
}
