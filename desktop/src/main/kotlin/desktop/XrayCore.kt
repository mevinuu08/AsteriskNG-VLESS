// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import app.AppState
import engine.proxy.buildLocalSocksInbound
import engine.proxy.toLocalProxyOptions
import engine.xray.XrayConfigFactory
import engine.xray.XrayConfigRequest
import engine.xray.XrayCoreLogPaths
import engine.xray.XrayProtocols
import engine.xray.XrayProxyOutboundServer
import engine.xray.XrayTags
import engine.xray.buildXrayOutboundPlan
import engine.xray.buildXrayOutbounds
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.isExecutable
import kotlin.io.path.readText
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal data class Traffic(val down: Long, val up: Long)

/** The official Xray program, run in the background as this user. */
internal class XrayCore(private val folder: Path, private val pidFile: Path) {
    private val program: Path = folder.resolve(if (DesktopOs.current == DesktopOs.Windows) "xray.exe" else "xray")

    /** Kills an Xray that outlived a crash of this app. The process id is only trusted if it is still Xray. */
    fun stopLeftover() {
        if (!pidFile.exists()) return
        val pid = pidFile.readText().trim().toLongOrNull()
        pid?.let(ProcessHandle::of)?.orElse(null)
            ?.takeIf { handle -> handle.info().command().orElse(null)?.let(Path::of)?.fileName == program.fileName }
            ?.destroy()
        pidFile.deleteIfExists()
    }

    /** Returns once the local port answers. */
    suspend fun start(state: DesktopState): RunningCore {
        check(!isPortInUse(state.port)) {
            "Port ${state.port} is used by another program. Choose another one in Settings."
        }
        val statsPort = freePort()
        val core = launch(buildDesktopConfig(state.toAppState(), statsPort), statsPort, log = true)
        writePrivate(pidFile, core.pid.toString())
        try {
            core.awaitPort(state.port)
        } catch (error: Throwable) {
            stop(core)
            throw error
        }
        return core
    }

    fun stop(core: RunningCore) {
        core.stop()
        pidFile.deleteIfExists()
    }

    /** Milliseconds for each server id, or null when it did not answer. */
    suspend fun measure(servers: List<DesktopServer>, url: String, onResult: (Int, Long?) -> Unit) {
        if (servers.isEmpty()) return
        val ports = servers.associate { it.id to freePort() }
        val core = try {
            launch(buildTestConfig(servers, ports), statsPort = null, log = false)
                .also { core -> core.closeOnFailure { core.awaitPort(ports.values.last()) } }
        } catch (error: IllegalStateException) {
            // One server Xray can't use would fail the whole group, so find it by testing them apart.
            if (servers.size == 1) {
                onResult(servers.single().id, null)
            } else {
                servers.forEach { measure(listOf(it), url, onResult) }
            }
            return
        }
        try {
            val slots = Semaphore(ParallelTests)
            coroutineScope {
                servers.map { server ->
                    async(Dispatchers.IO) {
                        slots.withPermit { onResult(server.id, measureThrough(ports.getValue(server.id), url)) }
                    }
                }.awaitAll()
            }
        } finally {
            core.stop()
        }
    }

    private suspend fun launch(config: String, statsPort: Int?, log: Boolean): RunningCore = withContext(Dispatchers.IO) {
        check(program.isExecutable()) { "The Xray program is missing from this copy of the app. Download the app again." }
        val process = ProcessBuilder(program.toString(), "run", "-c", "stdin:")
            .directory(folder.toFile())
            .redirectErrorStream(true)
            .apply { environment()["XRAY_LOCATION_ASSET"] = folder.toString() }
            .start()
        val core = RunningCore(process, statsPort, log)
        // Passed through a pipe, so server keys never appear in the process list or in a file.
        try {
            process.outputStream.use { it.write(config.toByteArray()) }
        } catch (_: IOException) {
            // It ended before reading everything. awaitPort reports why.
        }
        core
    }

    private companion object {
        const val ParallelTests = 8
    }
}

internal class RunningCore(private val process: Process, private val statsPort: Int?, log: Boolean) {
    val pid: Long get() = process.pid()
    val ended = CompletableDeferred<Unit>()

    @Volatile
    private var lastLine = ""

    init {
        Thread.ofVirtual().start {
            val _ = runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    if (line.isNotBlank()) lastLine = line
                    if (log) AppLog.add(line)
                }
            }
            process.waitFor()
            ended.complete(Unit)
        }
    }

    suspend fun awaitPort(port: Int) {
        val started = TimeSource.Monotonic.markNow()
        while (!isPortInUse(port)) {
            check(process.isAlive) {
                delay(PortPollInterval) // Lets the last line arrive.
                "Xray could not start: ${lastLine.substringAfterLast("> ").ifBlank { "no reason given" }}"
            }
            check(started.elapsedNow().inWholeSeconds < StartTimeoutSeconds) { "Xray took too long to start." }
            delay(PortPollInterval)
        }
    }

    suspend fun closeOnFailure(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            stop()
            throw error
        }
    }

    fun stop() {
        process.destroy()
        if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
    }

    suspend fun traffic(): Traffic? = withContext(Dispatchers.IO) {
        val port = statsPort ?: return@withContext null
        runCatching {
            val connection = URI("http://$LoopbackHost:$port/debug/vars").toURL().openConnection(Proxy.NO_PROXY)
            connection.connectTimeout = StatsTimeoutMillis
            connection.readTimeout = StatsTimeoutMillis
            parseTraffic(connection.getInputStream().bufferedReader().use { it.readText() })
        }.getOrNull()
    }

    private companion object {
        val PortPollInterval = 40.milliseconds
        const val StartTimeoutSeconds = 15
        const val StatsTimeoutMillis = 1_000
    }
}

internal fun parseTraffic(json: String): Traffic? {
    val outbounds = Json.parseToJsonElement(json).jsonObject["stats"]?.jsonObject?.get("outbound")?.jsonObject ?: return null
    val proxy = outbounds[XrayTags.PROXY]?.jsonObject ?: return Traffic(0, 0)
    fun value(name: String) = proxy[name]?.jsonPrimitive?.longOrNull ?: 0
    return Traffic(down = value("downlink"), up = value("uplink"))
}

internal fun buildDesktopConfig(appState: AppState, statsPort: Int): String {
    val selected = appState.proxyServers.first { it.id == appState.selectedProxyServerId }
    val config = XrayConfigFactory.buildXrayConfig(
        flowMetadata = null,
        request = XrayConfigRequest(
            appState = appState,
            selectedServer = selected,
            // This inbound answers both SOCKS and HTTP, so one port serves every kind of program.
            inbounds = listOf(
                buildLocalSocksInbound(appState, XrayTags.LOCAL_SOCKS_INBOUND, appState.toLocalProxyOptions()),
            ),
            dnsHijackInboundTags = emptyList(),
        ),
        coreLogPaths = XrayCoreLogPaths(accessLogPath = "", errorLogPath = ""),
        outboundPlan = appState.buildXrayOutboundPlan(selected),
    )
    val stats = buildJsonObject {
        putJsonObject("stats") {}
        putJsonObject("policy") {
            putJsonObject("system") {
                put("statsOutboundUplink", true)
                put("statsOutboundDownlink", true)
            }
        }
        putJsonObject("metrics") {
            put("tag", "metrics")
            put("listen", "$LoopbackHost:$statsPort")
        }
    }
    return JsonObject(Json.parseToJsonElement(config).jsonObject + stats).toString()
}

/** Gives every server a port of its own, so one Xray can test them all. */
internal fun buildTestConfig(servers: List<DesktopServer>, ports: Map<Int, Int>): String {
    fun tag(server: DesktopServer) = "test-${server.id}"
    return buildJsonObject {
        putJsonObject("log") { put("loglevel", "warning") }
        putJsonArray("inbounds") {
            servers.forEach { server ->
                add(
                    buildJsonObject {
                        put("tag", tag(server))
                        put("listen", LoopbackHost)
                        put("port", ports.getValue(server.id))
                        put("protocol", XrayProtocols.HTTP)
                    },
                )
            }
        }
        put(
            "outbounds",
            buildXrayOutbounds(
                appState = DesktopState().toAppState(),
                proxyOutbounds = servers.map { XrayProxyOutboundServer(tag = tag(it), server = it.server) },
            ),
        )
        putJsonObject("routing") {
            putJsonArray("rules") {
                servers.forEach { server ->
                    add(
                        buildJsonObject {
                            put("type", "field")
                            put("inboundTag", buildJsonArray { add(JsonPrimitive(tag(server))) })
                            put("outboundTag", tag(server))
                        },
                    )
                }
            }
        }
    }.toString()
}

/** The second request reuses the connection, so it shows the delay without the first handshake. */
private fun measureThrough(port: Int, url: String): Long? = runCatching {
    val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress(LoopbackHost, port))
    (1..2).minOf {
        val started = TimeSource.Monotonic.markNow()
        val connection = URI(url).toURL().openConnection(proxy) as HttpURLConnection
        connection.connectTimeout = TestTimeoutMillis
        connection.readTimeout = TestTimeoutMillis
        connection.instanceFollowRedirects = false
        check(connection.responseCode in 200..399)
        connection.inputStream.use { it.readAllBytes() }
        started.elapsedNow().inWholeMilliseconds
    }
}.getOrNull()

private const val TestTimeoutMillis = 8_000

internal fun freePort(): Int = ServerSocket(0, 1, java.net.InetAddress.getByName(LoopbackHost)).use { it.localPort }

internal fun isPortInUse(port: Int): Boolean = runCatching {
    Socket().use { it.connect(InetSocketAddress(LoopbackHost, port), 300) }
}.isSuccess

/** Packaged next to the app; [XrayFolderVariable] points to it while developing. */
internal fun findXrayFolder(): Path {
    System.getenv(XrayFolderVariable)?.let { return Path.of(it).toAbsolutePath() }
    val classFile = Path.of(XrayCore::class.java.protectionDomain.codeSource.location.toURI())
    return classFile.toAbsolutePath().normalize().parent.resolve("xray")
}

private const val XrayFolderVariable = "XRAY_DIR"
