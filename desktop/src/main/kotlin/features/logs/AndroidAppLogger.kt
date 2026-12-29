// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.logs

import desktop.AppLog

/** Stands in for the Android logger, so shared code can report problems on a desktop too. */
internal object AndroidAppLogger {
    fun warn(tag: String, message: String, error: Throwable? = null) {
        AppLog.add("$tag: $message" + error?.message?.let { " ($it)" }.orEmpty())
    }
}
