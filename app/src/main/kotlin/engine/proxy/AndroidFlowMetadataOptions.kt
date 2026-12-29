// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.proxy

import android.content.Context
import java.io.File
import java.util.UUID
import utils.writeAtomically

/** Compiled in the app process; the service only receives the resulting config. */
@Synchronized
internal fun Context.flowMetadataOptions(port: Int): LocalProxyOptions {
    val file = File(applicationContext.filesDir, "flow-metadata-token")
    val token = if (file.isFile) {
        file.readText().trim()
    } else {
        UUID.randomUUID().toString().replace("-", "").also { value ->
            writeAtomically(file) { it.write(value.toByteArray(Charsets.US_ASCII)) }
        }
    }
    require(token.matches(Regex("[0-9a-f]{32}"))) { "Invalid bridge credential" }
    return LocalProxyOptions(
        listenAddress = LocalProxyLoopbackAddress,
        port = port,
        username = FlowMetadataUsername,
        password = token,
    )
}
