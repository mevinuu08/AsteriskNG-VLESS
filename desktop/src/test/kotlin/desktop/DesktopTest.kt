// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import features.proxy.server.model.VLESS
import features.proxy.server.usecase.ProxyServerImportSource
import features.vless.parseAndValidateVlessUri
import java.nio.file.Files
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopTest {
    private fun link(name: String, host: String = "example.com") =
        "vless://1a7bb712-ed67-479e-a70c-573177eb354e@$host:443?encryption=none&security=tls&sni=$host&type=ws&path=%2Fa#$name"

    private fun server(name: String, host: String = "example.com"): VLESS = parseAndValidateVlessUri(link(name, host)).getOrThrow()

    private fun temporaryFiles() = DesktopFiles(Files.createTempDirectory("asterisk").resolve("app"))

    @Test
    fun addingTheSameLinkTwiceKeepsOneServerAndSelectsIt() {
        val once = DesktopState().addServers(OwnServersGroupId, listOf(server("a")))
        val twice = once.addServers(OwnServersGroupId, listOf(server("a")))
        assertEquals(once, twice)
        assertEquals(once.servers.single().id, once.selectedServerId)
    }

    @Test
    fun updatingASubscriptionKeepsTheSelectedServer() {
        val first = DesktopState(subscriptions = listOf(DesktopSubscription(1, "s", "https://s.example")), nextId = 2)
            .replaceSubscriptionServers(1, listOf(server("a"), server("b", "b.example")), now = 5)
        val selected = first.copy(selectedServerId = first.servers.last().id)
        val updated = selected.replaceSubscriptionServers(1, listOf(server("b", "moved.example"), server("c", "c.example")), now = 6)
        assertEquals("moved.example", updated.selectedServer?.server?.server)
        assertEquals(2, updated.servers.map { it.id }.distinct().size)
        assertEquals(6, updated.subscriptions.single().updatedAtMillis)
    }

    @Test
    fun removingASubscriptionRemovesItsServersOnly() {
        val state = DesktopState(subscriptions = listOf(DesktopSubscription(1, "s", "https://s.example")), nextId = 2)
            .addServers(OwnServersGroupId, listOf(server("own", "own.example")))
            .replaceSubscriptionServers(1, listOf(server("a")), now = 1)
        val left = state.removeSubscription(1)
        assertEquals(listOf("own"), left.servers.map { it.server.remarks })
        assertTrue(left.subscriptions.isEmpty())
    }

    @Test
    fun stateSurvivesSavingAndIsPrivate() {
        val files = temporaryFiles()
        val state = DesktopState(port = 2080).addServers(OwnServersGroupId, listOf(server("a")))
        files.saveState(state)
        assertEquals(state, files.loadState())
        val saved = files.directory.resolve("settings.json")
        if ("posix" in saved.fileSystem.supportedFileAttributeViews()) {
            assertEquals(setOf("OWNER_READ", "OWNER_WRITE"), Files.getPosixFilePermissions(saved).map { it.name }.toSet())
        }
    }

    @Test
    fun unreadableStateIsKeptAside() {
        val files = temporaryFiles()
        files.directory.resolve("settings.json").writeText("{broken")
        assertEquals(DesktopState(), files.loadState())
        assertEquals("{broken", files.directory.resolve("settings-unreadable.json").readText())
    }

    @Test
    fun configListensOnThisComputerOnlyAndSendsTrafficToTheServer() {
        val state = DesktopState(port = 2080).addServers(OwnServersGroupId, listOf(server("a")))
        val config = Json.parseToJsonElement(buildDesktopConfig(state.toAppState(), statsPort = 2081)).jsonObject
        val inbound = config.getValue("inbounds").jsonArray.single().jsonObject
        assertEquals("127.0.0.1", inbound.getValue("listen").jsonPrimitive.content)
        assertEquals("2080", inbound.getValue("port").jsonPrimitive.content)
        assertEquals("proxy", config.getValue("outbounds").jsonArray.first().jsonObject.getValue("tag").jsonPrimitive.content)
        assertEquals("127.0.0.1:2081", config.getValue("metrics").jsonObject.getValue("listen").jsonPrimitive.content)
    }

    @Test
    fun subscriptionTextMayBeBase64AndSkipsOtherServerTypes() = runBlocking {
        val text = listOf(link("a"), "trojan://secret@t.example:443#t", link("b", "b.example")).joinToString("\n")
        val encoded = java.util.Base64.getEncoder().encodeToString(text.toByteArray())
        val found = readServers(encoded, ProxyServerImportSource.SubscriptionUrl)
        assertEquals(listOf("a", "b"), found.servers.map { it.remarks })
        assertEquals(1, found.skipped)
    }

    @Test
    fun onlyWebAddressesAreSubscriptions() {
        assertNull(parseWebAddress("file:///etc/passwd"))
        assertNull(parseWebAddress("example.com/list"))
        assertEquals("s.example", parseWebAddress(" https://s.example/list ")?.host)
    }

    @Test
    fun trafficIsReadFromXraysCounters() {
        val json = """{"stats":{"outbound":{"proxy":{"downlink":9000,"uplink":70},"direct":{"downlink":5,"uplink":5}}}}"""
        assertEquals(Traffic(down = 9000, up = 70), parseTraffic(json))
        assertEquals(Traffic(0, 0), parseTraffic("""{"stats":{"outbound":{}}}"""))
    }

    // System proxy

    private class FakeProxy(var value: String = "original") : SystemProxy {
        var failOnEnable = false

        override fun read() = value

        override fun enable(port: Int) {
            value = "ours:$port"
            if (failOnEnable) error("not allowed")
        }

        override fun restore(saved: String) {
            value = saved
        }
    }

    @Test
    fun theOriginalProxyComesBackAfterACrash() {
        val files = temporaryFiles()
        val proxy = FakeProxy()
        ProxyGuard(files, proxy, LoginRepair.None).enable(1)
        // A new copy of the app starts while the setting is still ours, and connects again.
        val restarted = ProxyGuard(files, proxy, LoginRepair.None)
        restarted.enable(2)
        assertEquals("ours:2", proxy.value)
        restarted.restore()
        assertEquals("original", proxy.value)
        assertFalse(files.restoreProxy.exists())
    }

    @Test
    fun aFailedChangeIsUndone() {
        val files = temporaryFiles()
        val proxy = FakeProxy().apply { failOnEnable = true }
        assertThrows(IllegalStateException::class.java) { ProxyGuard(files, proxy, LoginRepair.None).enable(1) }
        assertEquals("original", proxy.value)
        assertFalse(files.restoreProxy.exists())
    }

    @Test
    fun macRestoresEveryActiveService() {
        val calls = mutableListOf<List<String>>()
        val proxy = MacProxy { command ->
            val arguments = command.drop(1)
            calls += arguments
            CommandResult(
                0,
                when (arguments.first()) {
                    "-listallnetworkservices" -> "An asterisk (*) denotes that a network service is disabled.\nWi-Fi\n*Old VPN\nUSB 10/100 LAN"
                    "-getwebproxy" -> "Enabled: Yes\nServer: office.example\nPort: 8080\nAuthenticated Proxy Enabled: 0"
                    "-getsecurewebproxy", "-getsocksfirewallproxy" -> "Enabled: No\nServer: \nPort: 0\nAuthenticated Proxy Enabled: 0"
                    "-getproxybypassdomains" -> "There aren't any bypass domains set on ${arguments[1]}."
                    "-getautoproxyurl" -> "URL: (null)\nEnabled: No"
                    else -> ""
                },
            )
        }
        val saved = proxy.read()
        proxy.enable(2080)
        assertTrue(listOf("-setsocksfirewallproxy", "USB 10/100 LAN", "127.0.0.1", "2080") in calls)
        assertTrue(calls.none { "*Old VPN" in it || "Old VPN" in it })
        calls.clear()
        proxy.restore(saved)
        assertTrue(listOf("-setwebproxy", "Wi-Fi", "office.example", "8080") in calls)
        assertTrue(listOf("-setwebproxystate", "Wi-Fi", "on") in calls)
        assertTrue(listOf("-setsecurewebproxystate", "Wi-Fi", "off") in calls)
        assertTrue(listOf("-setproxybypassdomains", "Wi-Fi", "Empty") in calls)
    }

    @Test
    fun gnomeRestoresWhatWasThere() {
        val values = mutableMapOf<String, String>().withDefault { "'none'" }
        val proxy = GnomeProxy { command ->
            val name = "${command[2]} ${command[3]}"
            if (command[1] == "set") values[name] = command[4]
            CommandResult(0, values.getValue(name))
        }
        values["org.gnome.system.proxy.http host"] = "'office.example'"
        val saved = proxy.read()
        proxy.enable(2080)
        assertEquals("'manual'", values["org.gnome.system.proxy mode"])
        assertEquals("'127.0.0.1'", values["org.gnome.system.proxy.http host"])
        proxy.restore(saved)
        assertEquals("'none'", values["org.gnome.system.proxy mode"])
        assertEquals("'office.example'", values["org.gnome.system.proxy.http host"])
    }

    @Test
    fun otherLinuxDesktopsHaveNoSettingToChange() {
        assertNull(linuxProxy("sway") { CommandResult(127, "not found") })
        assertTrue(linuxProxy("KDE") { CommandResult(0, "6") } is KdeProxy)
    }

    @Test
    fun windowsBypassCoversPrivateNetworksOnly() {
        val entries = WindowsBypass.split(";")
        assertTrue(entries.containsAll(listOf("172.16.*", "172.31.*", "192.168.*", "<local>")))
        assertFalse("172.32.*" in entries)
    }

    @Test
    fun startupFilesQuoteThePath() {
        assertTrue("<string>/Apps/A &amp; B</string>" in macLaunchAgent("/Apps/A & B"))
        assertTrue("Exec=\"/opt/My App/AsteriskNG\" --restore-proxy" in linuxAutostart("/opt/My App/AsteriskNG"))
    }

    @Test
    fun sizesAreShort() {
        assertEquals("0 KB", formatBytes(0))
        assertEquals("1.5 MB", formatBytes(1_572_864))
        assertEquals("250 MB", formatBytes(262_144_000))
    }
}
