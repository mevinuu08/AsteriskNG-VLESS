// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlinx.serialization.json.Json

internal enum class DesktopOs {
    Windows,
    Mac,
    Linux,
    ;

    companion object {
        val current: DesktopOs = System.getProperty("os.name").lowercase().let { name ->
            when {
                name.startsWith("windows") -> Windows
                name.startsWith("mac") -> Mac
                else -> Linux
            }
        }
    }
}

internal class DesktopFiles(val directory: Path) {
    val restoreProxy: Path = directory.resolve("restore-proxy.json")
    val core: Path = directory.resolve("xray.pid")
    private val state: Path = directory.resolve("settings.json")
    private var lock: FileLock? = null

    init {
        directory.createDirectories()
        if (isPosix(directory)) Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"))
    }

    /** False when the app is already running for this user. */
    fun lock(): Boolean {
        val channel = FileChannel.open(
            directory.resolve("lock"),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
        )
        lock = channel.tryLock()
        return lock != null
    }

    fun loadState(): DesktopState {
        if (!state.exists()) return DesktopState()
        return runCatching { StateJson.decodeFromString<DesktopState>(state.readText()) }.getOrElse {
            // Never overwrite servers that could not be read.
            Files.move(state, directory.resolve("settings-unreadable.json"), StandardCopyOption.REPLACE_EXISTING)
            AppLog.add("The saved servers could not be read. They were kept in settings-unreadable.json.")
            DesktopState()
        }
    }

    fun saveState(value: DesktopState) = writePrivate(state, StateJson.encodeToString(value))

    companion object {
        private val StateJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun default(): DesktopFiles {
            val home = Path.of(System.getProperty("user.home"))
            val folder = when (DesktopOs.current) {
                DesktopOs.Windows -> envPath("LOCALAPPDATA") ?: home.resolve("AppData/Local")
                DesktopOs.Mac -> home.resolve("Library/Application Support")
                DesktopOs.Linux -> envPath("XDG_CONFIG_HOME") ?: home.resolve(".config")
            }
            return DesktopFiles(folder.resolve("AsteriskNG"))
        }
    }
}

internal fun envPath(name: String): Path? = System.getenv(name)?.takeIf(String::isNotBlank)?.let(Path::of)

private fun isPosix(path: Path) = "posix" in path.fileSystem.supportedFileAttributeViews()

/** Written next to the target and moved over it, readable by this user only: it can hold server keys. */
internal fun writePrivate(target: Path, text: String) {
    val temporary = target.resolveSibling("${target.fileName}.new")
    temporary.deleteIfExists()
    if (isPosix(target.parent)) {
        Files.createFile(temporary, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
    }
    Files.writeString(temporary, text)
    try {
        Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
    }
}
