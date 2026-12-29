// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package app.modes

import android.os.Build

fun Int.supportsRootDeepSleep(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isRootRunMode()

// AEN1 mode bits are independent of the application's run-mode identifiers.
internal fun Int.enhancementModeBit(): Int = when (this) {
    RunModeTproxy -> 1
    RunModeTun2Socks -> 2
    RunModeBpf2Socks -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) 4 else 0
    else -> 0
}

fun Int.supportsAppListEnhancement(): Boolean = enhancementModeBit() != 0
