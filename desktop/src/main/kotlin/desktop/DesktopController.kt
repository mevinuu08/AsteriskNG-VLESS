// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import app.DefaultConnectionTestUrl
import features.proxy.server.usecase.ProxyServerImportSource
import features.vless.VpnExitIpChecker
import features.vless.VpnExitIpInfo
import features.vless.parseAndValidateVlessUri
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class ConnectionPhase { Off, Connecting, On, Disconnecting }

internal data class Connection(
    val phase: ConnectionPhase = ConnectionPhase.Off,
    val since: Instant? = null,
    val error: String? = null,
    /** False when this desktop has no proxy setting the app can change, or the user turned it off. */
    val systemProxySet: Boolean = false,
    val exitAddress: VpnExitIpInfo? = null,
)

internal sealed interface Delay {
    data object Testing : Delay
    data object NoReply : Delay
    data class Millis(val value: Long) : Delay
}

internal class DesktopController(
    private val files: DesktopFiles,
    private val xray: XrayCore,
    private val guard: ProxyGuard,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow(files.loadState())
    private val mutableConnection = MutableStateFlow(Connection())
    private val mutableDelays = MutableStateFlow<Map<Int, Delay>>(emptyMap())
    private val mutableMessage = MutableStateFlow<String?>(null)
    private val switching = Mutex()
    private val saving = Mutex()
    private var core: RunningCore? = null
    private var exitAddressJob: Job? = null

    val state: StateFlow<DesktopState> = mutableState
    val connection: StateFlow<Connection> = mutableConnection
    val delays: StateFlow<Map<Int, Delay>> = mutableDelays
    val message: StateFlow<String?> = mutableMessage
    val canSetSystemProxy: Boolean get() = guard.isSupported

    fun showMessage(text: String?) {
        mutableMessage.value = text
    }

    fun update(change: (DesktopState) -> DesktopState) {
        mutableState.update(change)
        scope.launch(Dispatchers.IO) {
            // Reads the newest state inside the lock, so an older one is never written last.
            saving.withLock {
                runCatching { files.saveState(mutableState.value) }
                    .onFailure { showMessage("Your changes couldn't be saved: ${it.message}") }
            }
        }
    }

    // Connection

    fun toggle() = scope.launch {
        switching.withLock { if (core == null) connect() else disconnect() }
    }

    fun select(id: Int) {
        if (state.value.selectedServerId == id) return
        update { it.copy(selectedServerId = id) }
        reconnect()
    }

    /** Applies a changed server, port or proxy choice to a connection that is already on. */
    fun reconnect() = scope.launch {
        switching.withLock {
            if (core == null) return@withLock
            disconnect()
            if (state.value.selectedServer != null) connect()
        }
    }

    private suspend fun connect() {
        val wanted = state.value
        if (wanted.selectedServer == null) return
        mutableConnection.value = Connection(ConnectionPhase.Connecting)
        try {
            withContext(Dispatchers.IO) {
                val started = xray.start(wanted)
                core = started
                if (wanted.setSystemProxy) guard.enable(wanted.port)
                scope.launch { watch(started) }
            }
            mutableConnection.value = Connection(
                phase = ConnectionPhase.On,
                since = Instant.now(),
                systemProxySet = wanted.setSystemProxy && guard.isSupported,
            )
            lookUpExitAddress()
            // Xray starts even when the server is gone, so ask the server too.
            testDelays(setOfNotNull(wanted.selectedServerId))
        } catch (error: Throwable) {
            withContext(Dispatchers.IO) { core?.let(xray::stop) }
            core = null
            mutableConnection.value = Connection(error = error.message ?: error.javaClass.simpleName)
            if (error is CancellationException) throw error
        }
    }

    private suspend fun disconnect(error: String? = null) {
        mutableConnection.update { it.copy(phase = ConnectionPhase.Disconnecting) }
        exitAddressJob?.cancel()
        val problem = withContext(Dispatchers.IO) { stopNow() }
        mutableConnection.value = Connection(error = error ?: problem)
    }

    /** The proxy setting goes first, so nothing is left pointing at a program that has stopped. */
    @Synchronized
    private fun stopNow(): String? {
        val problem = runCatching { guard.restore() }.exceptionOrNull()?.message
        core?.let(xray::stop)
        core = null
        return problem
    }

    /** Also called while the computer shuts down, so it must not suspend. */
    fun shutDown() {
        stopNow()
    }

    private suspend fun watch(started: RunningCore) {
        started.ended.await()
        switching.withLock {
            if (core === started) disconnect("Xray stopped unexpectedly, so you are no longer protected. See Logs for the reason.")
        }
    }

    fun lookUpExitAddress() {
        exitAddressJob?.cancel()
        exitAddressJob = scope.launch {
            mutableConnection.update { it.copy(exitAddress = null) }
            val found = VpnExitIpChecker.fetch(state.value.port, "", "").getOrNull() ?: return@launch
            // Without the local proxy the answer would be this computer's own address.
            if (found.viaLocalProxy) mutableConnection.update { it.copy(exitAddress = found) }
        }
    }

    suspend fun traffic(): Traffic? = core?.traffic()

    // Servers

    fun addFromText(text: String) = scope.launch {
        val found = runCatching { readServers(text, ProxyServerImportSource.Clipboard) }.getOrNull()
        if (found == null || found.servers.isEmpty()) {
            showMessage("That isn't a complete vless:// link.")
            return@launch
        }
        val before = state.value.servers.size
        update { it.addServers(OwnServersGroupId, found.servers) }
        val added = state.value.servers.size - before
        showMessage(
            when {
                added == 0 -> "You already have that server."
                found.skipped > 0 -> "Added ${servers(added)}. ${found.skipped} couldn't be used."
                else -> "Added ${servers(added)}."
            },
        )
    }

    /** Returns what is wrong with the link, or null once it is saved. */
    fun saveServer(id: Int, name: String, link: String): String? {
        val server = parseAndValidateVlessUri(link).getOrNull() ?: return "That isn't a complete vless:// link."
        server.remarks = name.trim()
        if (server.validateFull().isNotEmpty()) return "Give the server a name."
        val changed = state.value.servers.firstOrNull { it.id == id }?.server != server
        update { old -> old.copy(servers = old.servers.map { if (it.id == id) it.copy(server = server) else it }) }
        if (changed && state.value.selectedServerId == id) reconnect()
        return null
    }

    fun removeServer(id: Int) = afterRemoval { it.removeServer(id) }

    private fun afterRemoval(change: (DesktopState) -> DesktopState) {
        val selected = state.value.selectedServerId
        update(change)
        if (state.value.selectedServerId != selected) reconnect()
    }

    fun testDelays(ids: Set<Int>? = null) = scope.launch {
        val chosen = state.value.servers.filter { (ids == null || it.id in ids) && delays.value[it.id] != Delay.Testing }
        mutableDelays.update { old -> old + chosen.associate { it.id to Delay.Testing } }
        try {
            xray.measure(chosen, DefaultConnectionTestUrl) { id, millis ->
                mutableDelays.update { it + (id to (millis?.let(Delay::Millis) ?: Delay.NoReply)) }
            }
        } catch (error: IllegalStateException) {
            showMessage(error.message)
        } finally {
            mutableDelays.update { old -> old.mapValues { [_, value] -> if (value == Delay.Testing) Delay.NoReply else value } }
        }
    }

    // Subscriptions

    fun addSubscription(name: String, url: String) {
        val address = checkNotNull(parseWebAddress(url))
        val id = state.value.nextId
        update {
            it.copy(
                subscriptions = it.subscriptions + DesktopSubscription(id, name.trim().ifEmpty { address.host }, address.toString()),
                nextId = id + 1,
            )
        }
        updateSubscription(id)
    }

    fun updateSubscription(id: Int) = scope.launch {
        val subscription = state.value.subscriptions.firstOrNull { it.id == id } ?: return@launch
        showMessage("Updating ${subscription.name}…")
        try {
            val port = state.value.port.takeIf { connection.value.phase == ConnectionPhase.On }
            val found = readServers(downloadSubscription(subscription.url, port), ProxyServerImportSource.SubscriptionUrl)
            check(found.servers.isNotEmpty()) { "There are no VLESS servers in it." }
            val selected = state.value.selectedServer
            update { it.replaceSubscriptionServers(id, found.servers, System.currentTimeMillis()) }
            if (selected != null && state.value.selectedServer?.server != selected.server) reconnect()
            val skipped = if (found.skipped > 0) " ${found.skipped} couldn't be used." else ""
            showMessage("${subscription.name} has ${servers(found.servers.size)}.$skipped")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            showMessage("${subscription.name} couldn't be updated. ${error.message.orEmpty()}")
        }
    }

    fun removeSubscription(id: Int) = afterRemoval { it.removeSubscription(id) }
}

internal fun servers(count: Int) = if (count == 1) "1 server" else "$count servers"
