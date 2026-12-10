package ru.ravel.ultunnel.utils.speedtest

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class IperfSessionEndpointTest {
    @Test
    fun derivesPanelFromArbitraryRuntimeSni() {
        for (sni in listOf("panel.example.com", "https://panel.example.com/")) {
            assertEquals("https://panel.example.com/sub/speedtest/iperf/session", IperfSessionEndpoint.resolve(null, null, sni))
        }
        assertThrows(IOException::class.java) { IperfSessionEndpoint.resolve(null, null, null) }
        assertThrows(IOException::class.java) { IperfSessionEndpoint.fromSni("https://panel.example.com/path?secret=key") }
    }

    @Test
    fun extractsSelectedOutboundSniThroughDetour() {
        val config = """{"outbounds":[
            {"tag":"unrelated","type":"anytls","tls":{"server_name":"wrong.example.com"}},
            {"tag":"proxy","type":"selector","default":"selected","outbounds":["unrelated","selected"]},
            {"tag":"selected","type":"shadowsocks","detour":"tls-hop"},
            {"tag":"tls-hop","type":"anytls","tls":{"server_name":"panel.example.net"}}
        ]}"""
        assertEquals("panel.example.net", IperfSessionEndpoint.sniFromConfig(config))
        assertEquals(null, IperfSessionEndpoint.sniFromConfig("""{"outbounds":[{"tag":"proxy","type":"shadowsocks","server":"192.0.2.1"}]}"""))
    }

    @Test
    fun ignoresCamouflageSni() {
        for (node in listOf(
            """{"tag":"proxy","type":"shadowtls","tls":{"enabled":true,"server_name":"cover.example.com"}}""",
            """{"tag":"proxy","type":"vless","tls":{"enabled":true,"server_name":"cover.example.com","reality":{"enabled":true}}}""",
        )) assertEquals(null, IperfSessionEndpoint.sniFromConfig("""{"outbounds":[$node]}"""))
    }

    @Test
    fun sharesOnlyUnambiguousSniWithSiblingProtocols() {
        val panels = IperfSessionEndpoint.siblingSnis(listOf(
            "node-a-anytls" to "panel.example.com", "node-a-tuic" to "https://PANEL.example.com:443/",
            "node-a-shadowsocks" to null, "node-b-anytls" to "first.example.com", "node-b-tuic" to "second.example.com",
        ))
        assertEquals("https://panel.example.com", panels[IperfSessionEndpoint.serverKey("node-a-shadowsocks")])
        assertEquals(null, panels["node-b"])
        assertEquals(null, panels["node-c"])
    }

    @Test
    fun usesEntireConfiguredBaseBeforeSubscriptionFallback() {
        assertEquals("https://panel.example.com:19922/custom/sub/speedtest/iperf/session",
            IperfSessionEndpoint.resolve("https://panel.example.com:19922/custom/sub/", "https://other.example.com/sub/id"))
        assertEquals("https://sub.example.com/sub/speedtest/iperf/session",
            IperfSessionEndpoint.resolve(null, "https://sub.example.com/sub/id"))
        assertThrows(IOException::class.java) { IperfSessionEndpoint.resolve(null, null) }
        listOf("https://panel.example.com:0/sub", "https://panel.example.com/sub?secret=id", "https://user:pass@panel.example.com/sub").forEach {
            assertThrows(IOException::class.java) { IperfSessionEndpoint.resolve(it, null) }
        }
    }

    @Test
    fun preservesPublishedOriginAndSubscriptionAlias() {
        val cases = mapOf(
            "https://sub.example.com:19922/sub/AbC123xyz" to "https://sub.example.com:19922/sub/speedtest/iperf/session",
            "http://sub.example.com/custom/json/abc/?secret=hidden#fragment" to "http://sub.example.com/custom/json/speedtest/iperf/session",
            "https://[2001:db8::1]:19922/a%20b/sub/id%2Fpart" to "https://[2001:db8::1]:19922/a%20b/sub/speedtest/iperf/session",
        )
        cases.forEach { (source, expected) -> assertEquals(expected, IperfSessionEndpoint.fromSubscription(source)) }
    }

    @Test
    fun rejectsMissingSourceAndInvalidSubscriptionLinks() {
        listOf(null, "", "ftp://example.com/sub/id", "https://example.com/", "https://user:password@example.com/sub/id").forEach { source ->
            assertThrows(IOException::class.java) { IperfSessionEndpoint.fromSubscription(source) }
        }
    }
}
