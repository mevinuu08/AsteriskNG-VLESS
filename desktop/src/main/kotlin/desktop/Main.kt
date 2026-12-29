// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberWindowState
import java.awt.Dimension
import java.nio.file.Files
import java.nio.file.StandardWatchEventKinds
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.system.exitProcess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

private const val ShowRequest = "show"

fun main(arguments: Array<String>) {
    val files = DesktopFiles.default()
    if (!files.lock()) {
        // The running copy watches for this file and comes to the front.
        if (RestoreProxyFlag !in arguments) Files.writeString(files.directory.resolve(ShowRequest), "")
        return
    }
    val guard = ProxyGuard(files, SystemProxy.forThisComputer())
    val xray = XrayCore(findXrayFolder(), files.core)
    // Only does something after a crash or power cut.
    xray.stopLeftover()
    runCatching(guard::restore).onFailure { AppLog.add("${it.message}") }
    if (RestoreProxyFlag in arguments) return

    val controller = DesktopController(files, xray, guard, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    Runtime.getRuntime().addShutdownHook(Thread(controller::shutDown))
    val showRequests = MutableStateFlow(0)
    watchForShowRequests(files) { showRequests.update { it + 1 } }
    runWindow(controller, showRequests)
    exitProcess(0)
}

private fun runWindow(controller: DesktopController, showRequests: MutableStateFlow<Int>) = application {
    val state by controller.state.collectAsState()
    val connection by controller.connection.collectAsState()
    val requests by showRequests.collectAsState()
    var visible by remember { mutableStateOf(true) }
    val icon = remember { loadIcon() }
    val windowState = rememberWindowState(size = DpSize(860.dp, 640.dp), position = WindowPosition(Alignment.Center))

    // Kept outside the window, because a hidden window doesn't run its effects.
    LaunchedEffect(requests) {
        if (requests > 0) {
            visible = true
            windowState.isMinimized = false
        }
    }
    if (isTraySupported) {
        Tray(
            icon = icon,
            tooltip = if (connection.phase == ConnectionPhase.On) "AsteriskNG, connected" else "AsteriskNG, not connected",
            onAction = { visible = true },
            menu = {
                Item("Open AsteriskNG", onClick = { visible = true })
                Item(
                    text = if (connection.phase == ConnectionPhase.On) "Disconnect" else "Connect",
                    enabled = state.selectedServer != null &&
                        connection.phase in setOf(ConnectionPhase.On, ConnectionPhase.Off),
                    onClick = { controller.toggle() },
                )
                Separator()
                Item("Quit", onClick = ::exitApplication)
            },
        )
    }
    Window(
        onCloseRequest = {
            // Without a tray icon a hidden window could not be reached again.
            val stay = connection.phase == ConnectionPhase.On && state.keepRunningWhenClosed && isTraySupported
            if (stay) visible = false else exitApplication()
        },
        visible = visible,
        title = "AsteriskNG",
        icon = icon,
        state = windowState,
    ) {
        LaunchedEffect(Unit) { window.minimumSize = Dimension(640, 480) }
        LaunchedEffect(requests) { if (requests > 0) window.toFront() }
        DesktopApp(controller, isTraySupported, active = visible && !windowState.isMinimized)
    }
}

private fun loadIcon(): BitmapPainter {
    val bytes = checkNotNull(DesktopController::class.java.getResourceAsStream("/icon.png")).use { it.readBytes() }
    return BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap())
}

/** Sleeps until the folder changes, so waiting costs nothing. */
private fun watchForShowRequests(files: DesktopFiles, onRequest: () -> Unit) {
    val request = files.directory.resolve(ShowRequest)
    request.deleteIfExists()
    val watcher = files.directory.fileSystem.newWatchService()
    files.directory.register(watcher, StandardWatchEventKinds.ENTRY_CREATE)
    Thread.ofPlatform().daemon().name("show-requests").start {
        while (true) {
            val key = watcher.take()
            key.pollEvents()
            if (request.exists()) {
                request.deleteIfExists()
                onRequest()
            }
            if (!key.reset()) return@start
        }
    }
}
