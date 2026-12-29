// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Kept in memory only, because log lines name the sites that were visited. */
internal object AppLog {
    private const val MaxLines = 500
    private val mutableLines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = mutableLines

    fun add(line: String) {
        if (line.isNotBlank()) mutableLines.update { (it + line.trimEnd()).takeLast(MaxLines) }
    }

    fun clear() {
        mutableLines.value = emptyList()
    }
}
