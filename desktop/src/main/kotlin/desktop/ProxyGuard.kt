// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Puts the computer's own proxy setting back, also after a crash or power cut. Otherwise browsers
 * would keep asking for a proxy that is no longer there, and the internet would look broken.
 */
internal class ProxyGuard(
    private val files: DesktopFiles,
    private val proxy: SystemProxy?,
    private val repairAtLogin: LoginRepair = LoginRepair.forThisComputer(),
) {
    val isSupported: Boolean get() = proxy != null

    @Synchronized
    fun enable(port: Int) {
        val proxy = proxy ?: return
        // A leftover file holds the real original, so it is never replaced by our own setting.
        if (!files.restoreProxy.exists()) writePrivate(files.restoreProxy, proxy.read())
        val _ = runCatching { repairAtLogin.add() }.onFailure { AppLog.add("Login repair was not set up: ${it.message}") }
        try {
            proxy.enable(port)
        } catch (error: Throwable) {
            val _ = runCatching { restore() }
            throw error
        }
    }

    @Synchronized
    fun restore() {
        if (!files.restoreProxy.exists()) return
        proxy?.restore(files.restoreProxy.readText())
        files.restoreProxy.deleteIfExists()
        val _ = runCatching { repairAtLogin.remove() }
    }
}

/** Runs the app once at the next login with [RestoreProxyFlag]. Only present while connected. */
internal interface LoginRepair {
    fun add()

    fun remove()

    companion object {
        fun forThisComputer(): LoginRepair {
            val launcher = System.getProperty("jpackage.app-path") ?: return None
            val home = Path.of(System.getProperty("user.home"))
            return when (DesktopOs.current) {
                DesktopOs.Windows -> WindowsRunOnce(launcher)
                DesktopOs.Mac -> StartupFile(
                    home.resolve("Library/LaunchAgents/org.asterisk.zcc.ang.restore.plist"),
                    macLaunchAgent(launcher),
                )
                DesktopOs.Linux -> StartupFile(
                    (envPath("XDG_CONFIG_HOME") ?: home.resolve(".config")).resolve("autostart/asteriskng-restore.desktop"),
                    linuxAutostart(System.getenv("APPIMAGE") ?: launcher),
                )
            }
        }

        val None = object : LoginRepair {
            override fun add() = Unit
            override fun remove() = Unit
        }
    }
}

internal const val RestoreProxyFlag = "--restore-proxy"

internal class StartupFile(private val path: Path, private val content: String) : LoginRepair {
    override fun add() {
        path.parent.createDirectories()
        path.writeText(content)
    }

    override fun remove() {
        path.deleteIfExists()
    }
}

private class WindowsRunOnce(private val launcher: String) : LoginRepair {
    override fun add() {
        // The key is missing until some program has used it.
        val _ = Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, Key)
        Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, Key, Name, "\"$launcher\" $RestoreProxyFlag")
    }

    override fun remove() {
        if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, Key, Name)) {
            Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, Key, Name)
        }
    }

    private companion object {
        const val Key = "Software\\Microsoft\\Windows\\CurrentVersion\\RunOnce"
        const val Name = "AsteriskNGRestoreProxy"
    }
}

internal fun macLaunchAgent(launcher: String): String {
    val path = launcher.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    return """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
        <plist version="1.0"><dict>
        <key>Label</key><string>org.asterisk.zcc.ang.restore</string>
        <key>ProgramArguments</key><array><string>$path</string><string>$RestoreProxyFlag</string></array>
        <key>RunAtLoad</key><true/>
        </dict></plist>
    """.trimIndent() + "\n"
}

/** The desktop entry format needs a double backslash for each escape inside quotes. */
internal fun linuxAutostart(launcher: String): String {
    val path = launcher.replace("\\", "\\\\\\\\").replace("\"", "\\\\\"").replace("$", "\\\\$").replace("`", "\\\\`")
        .replace("%", "%%")
    return "[Desktop Entry]\nType=Application\nName=AsteriskNG proxy repair\nNoDisplay=true\n" +
        "Exec=\"$path\" $RestoreProxyFlag\n"
}
