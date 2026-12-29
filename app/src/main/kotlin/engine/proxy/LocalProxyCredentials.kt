// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.proxy

import app.AppState
import java.security.SecureRandom

private const val GeneratedUsername = "asterisk"
private const val GeneratedPasswordLength = 20

// Without look-alike characters, because users may have to type the password into another app.
private const val PasswordAlphabet = "ABCDEFGHJKMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789"

/** Xray only asks for a login when both parts are set. */
internal fun hasLocalProxyCredentials(username: String, password: String): Boolean =
    username.isNotBlank() && password.isNotBlank()

internal val AppState.isLocalProxyProtected: Boolean
    get() = hasLocalProxyCredentials(localProxyUsername, localProxyPassword)

/** Fills in a random login, and never replaces one that already protects the proxy. */
internal fun AppState.withLocalProxyCredentials(): AppState {
    if (isLocalProxyProtected) return this
    return copy(
        localProxyUsername = localProxyUsername.trim().ifEmpty { GeneratedUsername },
        localProxyPassword = generateLocalProxyPassword(),
    )
}

internal fun generateLocalProxyPassword(): String {
    val random = SecureRandom()
    return String(CharArray(GeneratedPasswordLength) { PasswordAlphabet[random.nextInt(PasswordAlphabet.length)] })
}
