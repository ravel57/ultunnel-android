package ru.ravel.ultunnel.update

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class UltunnelUpdaterFallbackTest {

    @Test
    fun directSuccessDoesNotInvokeTunnelFallback() = runBlocking {
        var tunnelCalled = false
        var tempCalled = false
        val result = UltunnelUpdater.executeWithTunnelFallback(
            direct = { "direct-ok" },
            activeTunnelPortProvider = { 29001 },
            viaProxyPort = {
                tunnelCalled = true
                "tunnel-ok"
            },
            viaTemporaryTunnel = {
                tempCalled = true
                "temp-ok"
            },
        )
        assertEquals("direct-ok", result)
        assertFalse(tunnelCalled)
        assertFalse(tempCalled)
    }

    @Test
    fun directTransportFailureFallsBackToActiveTunnelPort() = runBlocking {
        var usedPort: Int? = null
        var tempCalled = false
        val result = UltunnelUpdater.executeWithTunnelFallback(
            direct = { throw SocketTimeoutException("blocked on mobile") },
            activeTunnelPortProvider = { 29123 },
            viaProxyPort = { port ->
                usedPort = port
                "via-active-tunnel"
            },
            viaTemporaryTunnel = {
                tempCalled = true
                "via-temp"
            },
        )
        assertEquals("via-active-tunnel", result)
        assertEquals(29123, usedPort)
        assertFalse(tempCalled)
    }

    @Test
    fun directTransportFailureFallsBackToTemporaryTunnelWhenVpnIsOff() = runBlocking {
        var tempCalled = false
        val result = UltunnelUpdater.executeWithTunnelFallback(
            direct = { throw IOException("connection reset") },
            activeTunnelPortProvider = { null },
            viaProxyPort = { error("should not be called directly") },
            viaTemporaryTunnel = {
                tempCalled = true
                "via-temp-tunnel"
            },
        )
        assertEquals("via-temp-tunnel", result)
        assertTrue(tempCalled)
    }

    @Test
    fun nonRetryableServerErrorDoesNotTriggerTunnelFallback() = runBlocking {
        var tunnelCalled = false
        var tempCalled = false
        try {
            UltunnelUpdater.executeWithTunnelFallback(
                direct = { throw UltunnelUpdater.NonRetryableUpdateException("HTTP 404") },
                activeTunnelPortProvider = { 29123 },
                viaProxyPort = {
                    tunnelCalled = true
                    "should-not-run"
                },
                viaTemporaryTunnel = {
                    tempCalled = true
                    "should-not-run"
                },
            )
            fail("Expected NonRetryableUpdateException")
        } catch (_: UltunnelUpdater.NonRetryableUpdateException) {
            // expected
        }
        assertFalse(tunnelCalled)
        assertFalse(tempCalled)
    }
}
