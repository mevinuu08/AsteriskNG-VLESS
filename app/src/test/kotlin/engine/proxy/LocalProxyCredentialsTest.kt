// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.proxy

import app.AppState
import features.settings.LocalProxyCredentialsError
import features.settings.LocalProxySettingsDraft
import features.settings.credentialsError
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalProxyCredentialsTest {
    @Test
    fun generatedLogin_isRandomAndRequiredByTheInbound() {
        val state = AppState().withLocalProxyCredentials()

        assertTrue(state.isLocalProxyProtected)
        assertEquals(20, state.localProxyPassword.length)
        assertNotEquals(state.localProxyPassword, AppState().withLocalProxyCredentials().localProxyPassword)

        val settings = buildLocalSocksInbound(state, "socks", state.toLocalProxyOptions())
            .getValue("settings").jsonObject
        assertEquals("password", settings.getValue("auth").jsonPrimitive.content)
        val user = settings.getValue("users").jsonArray.single().jsonObject
        assertEquals(state.localProxyUsername, user.getValue("user").jsonPrimitive.content)
        assertEquals(state.localProxyPassword, user.getValue("pass").jsonPrimitive.content)
    }

    @Test
    fun existingLogin_isNeverReplaced() {
        val state = AppState(localProxyUsername = "me", localProxyPassword = "secret")
        assertSame(state, state.withLocalProxyCredentials())
    }

    @Test
    fun incompleteLogin_isCompletedAndKeepsTheUsername() {
        val state = AppState(localProxyUsername = " me ").withLocalProxyCredentials()
        assertEquals("me", state.localProxyUsername)
        assertTrue(state.isLocalProxyProtected)
    }

    @Test
    fun defaultState_staysOpenSoExistingInstallsDoNotChange() {
        assertFalse(AppState().isLocalProxyProtected)
    }

    @Test
    fun allInterfaces_needsALogin() {
        val open = AppState(localProxyListenAllInterfaces = true)
        assertEquals("127.0.0.1", open.toLocalProxyOptions().listenAddress)
        assertEquals("127.0.0.1", open.copy(localProxyUsername = "me").toLocalProxyOptions().listenAddress)
        assertEquals("0.0.0.0", open.withLocalProxyCredentials().toLocalProxyOptions().listenAddress)
    }

    @Test
    fun settingsDraft_rejectsHalfALoginAndOpenAllInterfaces() {
        val draft = LocalProxySettingsDraft()
        assertNull(draft.credentialsError)
        assertNull(draft.copy(username = "me", password = "x", listenAllInterfaces = true).credentialsError)
        assertEquals(LocalProxyCredentialsError.Incomplete, draft.copy(username = "me").credentialsError)
        assertEquals(LocalProxyCredentialsError.Incomplete, draft.copy(password = "x").credentialsError)
        assertEquals(
            LocalProxyCredentialsError.RequiredForAllInterfaces,
            draft.copy(listenAllInterfaces = true).credentialsError,
        )
    }
}
