// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import com.sun.jna.NativeLibrary
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val LoopbackHost = "127.0.0.1"

/** Local and private addresses never go through the proxy. */
private val DirectHosts = listOf("localhost", "127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "*.local")

/** Changes the proxy setting that browsers and most apps follow. */
internal interface SystemProxy {
    /** The current setting, as text that [restore] understands. */
    fun read(): String

    fun enable(port: Int)

    fun restore(saved: String)

    companion object {
        fun forThisComputer(): SystemProxy? = when (DesktopOs.current) {
            DesktopOs.Windows -> WindowsProxy()
            DesktopOs.Mac -> MacProxy(::runCommand)
            DesktopOs.Linux -> linuxProxy(System.getenv("XDG_CURRENT_DESKTOP").orEmpty(), ::runCommand)
        }
    }
}

internal data class CommandResult(val exitCode: Int, val output: String)

internal typealias CommandRunner = (List<String>) -> CommandResult

internal fun runCommand(command: List<String>): CommandResult {
    val process = try {
        ProcessBuilder(command).redirectErrorStream(true).start()
    } catch (_: java.io.IOException) {
        return CommandResult(127, "${command.first()} was not found")
    }
    process.outputStream.close()
    Thread.startVirtualThread {
        if (!process.waitFor(CommandTimeoutSeconds, TimeUnit.SECONDS)) process.destroyForcibly()
    }
    val output = process.inputStream.bufferedReader().readText().trim()
    process.waitFor()
    return CommandResult(process.exitValue(), output)
}

private const val CommandTimeoutSeconds = 10L

private fun CommandRunner.require(vararg command: String): String {
    val result = this(command.toList())
    check(result.exitCode == 0) { "The computer's proxy setting could not be changed: ${result.output}" }
    return result.output
}

// Windows

@Serializable
internal data class WindowsProxySettings(
    val enabled: Int = 0,
    val server: String? = null,
    val bypass: String? = null,
    val scriptUrl: String? = null,
)

internal class WindowsProxy : SystemProxy {
    override fun read(): String = Json.encodeToString(
        WindowsProxySettings(
            enabled = if (has("ProxyEnable")) Advapi32Util.registryGetIntValue(User, SettingsKey, "ProxyEnable") else 0,
            server = text("ProxyServer"),
            bypass = text("ProxyOverride"),
            scriptUrl = text("AutoConfigURL"),
        ),
    )

    override fun enable(port: Int) = write(
        WindowsProxySettings(enabled = 1, server = "$LoopbackHost:$port", bypass = WindowsBypass),
    )

    override fun restore(saved: String) = write(Json.decodeFromString(saved))

    private fun write(settings: WindowsProxySettings) {
        setText("ProxyServer", settings.server)
        setText("ProxyOverride", settings.bypass)
        setText("AutoConfigURL", settings.scriptUrl)
        Advapi32Util.registrySetIntValue(User, SettingsKey, "ProxyEnable", settings.enabled)
        // Tells programs that are already open to read the setting again.
        val setOption = NativeLibrary.getInstance("wininet").getFunction("InternetSetOptionW")
        setOption.invokeInt(arrayOf<Any?>(null, SettingsChanged, null, 0))
        setOption.invokeInt(arrayOf<Any?>(null, Refresh, null, 0))
    }

    private fun has(name: String) = Advapi32Util.registryValueExists(User, SettingsKey, name)

    private fun text(name: String) = if (has(name)) Advapi32Util.registryGetStringValue(User, SettingsKey, name) else null

    private fun setText(name: String, value: String?) {
        if (value != null) {
            Advapi32Util.registrySetStringValue(User, SettingsKey, name, value)
        } else if (has(name)) {
            Advapi32Util.registryDeleteValue(User, SettingsKey, name)
        }
    }

    private companion object {
        val User: WinReg.HKEY = WinReg.HKEY_CURRENT_USER
        const val SettingsKey = "Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings"
        const val SettingsChanged = 39
        const val Refresh = 37
    }
}

/** Windows matches by text, so address ranges are spelled out as prefixes. */
internal val WindowsBypass: String =
    (listOf("localhost", "127.*", "10.*") + (16..31).map { "172.$it.*" } + listOf("192.168.*", "*.local", "<local>"))
        .joinToString(";")

// macOS

@Serializable
internal data class MacProxyEntry(val enabled: Boolean, val server: String, val port: String)

@Serializable
internal data class MacServiceProxy(
    val service: String,
    val entries: Map<String, MacProxyEntry>,
    val bypass: List<String>,
    val scriptEnabled: Boolean,
)

internal class MacProxy(private val run: CommandRunner) : SystemProxy {
    override fun read(): String = Json.encodeToString(
        services().map { service ->
            MacServiceProxy(
                service = service,
                entries = Kinds.associateWith { kind -> parseMacProxy(networksetup("-get$kind", service)) },
                bypass = networksetup("-getproxybypassdomains", service).lines()
                    .filter { it.isNotBlank() && ' ' !in it.trim() },
                scriptEnabled = "Enabled: Yes" in networksetup("-getautoproxyurl", service),
            )
        },
    )

    override fun enable(port: Int) = services().forEach { service ->
        Kinds.forEach { kind -> networksetup("-set$kind", service, LoopbackHost, port.toString()) }
        networksetup("-setproxybypassdomains", service, *DirectHosts.toTypedArray())
        networksetup("-setautoproxystate", service, "off")
    }

    override fun restore(saved: String) {
        val present = services()
        Json.decodeFromString<List<MacServiceProxy>>(saved).filter { it.service in present }.forEach { old ->
            old.entries.forEach { [kind, entry] ->
                if (entry.server.isNotBlank()) networksetup("-set$kind", old.service, entry.server, entry.port)
                networksetup("-set${kind}state", old.service, if (entry.enabled) "on" else "off")
            }
            networksetup("-setproxybypassdomains", old.service, *old.bypass.ifEmpty { listOf("Empty") }.toTypedArray())
            networksetup("-setautoproxystate", old.service, if (old.scriptEnabled) "on" else "off")
        }
    }

    /** The first line is a note, and an asterisk marks services that are switched off. */
    private fun services(): List<String> =
        networksetup("-listallnetworkservices").lines().drop(1).filter { it.isNotBlank() && !it.startsWith("*") }

    private fun networksetup(vararg arguments: String) = run.require("/usr/sbin/networksetup", *arguments)

    private companion object {
        val Kinds = listOf("webproxy", "securewebproxy", "socksfirewallproxy")
    }
}

internal fun parseMacProxy(output: String): MacProxyEntry {
    val values = output.lines().associate { it.substringBefore(':').trim() to it.substringAfter(':', "").trim() }
    return MacProxyEntry(
        enabled = values["Enabled"] == "Yes",
        server = values["Server"].orEmpty(),
        port = values["Port"].orEmpty(),
    )
}

// Linux

internal fun linuxProxy(desktop: String, run: CommandRunner): SystemProxy? {
    if (desktop.contains("KDE", ignoreCase = true)) {
        val version = listOf("6", "5").firstOrNull { run(listOf("kwriteconfig$it", "--version")).exitCode == 0 }
        if (version != null) return KdeProxy(version, run)
    }
    val mode = run(listOf("gsettings", "get", GnomeProxy.Root, "mode"))
    return if (mode.exitCode == 0) GnomeProxy(run) else null
}

/** Also followed by Cinnamon, Budgie, Unity and other desktops built on GNOME's settings. */
internal class GnomeProxy(private val run: CommandRunner) : SystemProxy {
    override fun read(): String = Json.encodeToString(
        Keys.associate { [schema, key] -> "$schema $key" to run.require("gsettings", "get", schema, key) },
    )

    override fun enable(port: Int) {
        listOf("http", "https", "socks").forEach { kind ->
            set("$Root.$kind", "host", "'$LoopbackHost'")
            set("$Root.$kind", "port", port.toString())
        }
        set("$Root.http", "use-authentication", "false")
        set(Root, "ignore-hosts", (DirectHosts + "::1").joinToString(", ", "[", "]") { "'$it'" })
        set(Root, "mode", "'manual'")
    }

    override fun restore(saved: String) = Json.decodeFromString<Map<String, String>>(saved).forEach { [name, value] ->
        set(name.substringBefore(' '), name.substringAfter(' '), value)
    }

    private fun set(schema: String, key: String, value: String) {
        run.require("gsettings", "set", schema, key, value)
    }

    companion object {
        const val Root = "org.gnome.system.proxy"
        private val Keys = listOf("http", "https", "socks").flatMap { listOf("$Root.$it" to "host", "$Root.$it" to "port") } +
            listOf("$Root.http" to "use-authentication", Root to "ignore-hosts", Root to "mode")
    }
}

internal class KdeProxy(private val version: String, private val run: CommandRunner) : SystemProxy {
    override fun read(): String = Json.encodeToString(
        Keys.associateWith { key -> run.require("kreadconfig$version", *Group, "--key", key) },
    )

    override fun enable(port: Int) = write(
        mapOf(
            "httpProxy" to "http://$LoopbackHost $port",
            "httpsProxy" to "http://$LoopbackHost $port",
            "socksProxy" to "socks://$LoopbackHost $port",
            "NoProxyFor" to DirectHosts.joinToString(","),
            "ProxyType" to "1",
        ),
    )

    override fun restore(saved: String) = write(Json.decodeFromString(saved))

    private fun write(values: Map<String, String>) {
        values.forEach { [key, value] ->
            if (value.isEmpty()) {
                run.require("kwriteconfig$version", *Group, "--key", key, "--delete")
            } else {
                run.require("kwriteconfig$version", *Group, "--key", key, value)
            }
        }
        // Tells open programs to read the setting again. They also read it when they start.
        val _ = run(
            listOf(
                "dbus-send", "--type=signal", "/KIO/Scheduler",
                "org.kde.KIO.Scheduler.reparseSlaveConfiguration", "string:",
            ),
        )
    }

    private companion object {
        val Group = arrayOf("--file", "kioslaverc", "--group", "Proxy Settings")
        val Keys = listOf("httpProxy", "httpsProxy", "socksProxy", "NoProxyFor", "ProxyType")
    }
}
