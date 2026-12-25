package com.touchbridge.app.core.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticProtocolTest {

    @Test
    fun formatAndParsePong_roundTripsSanitizedMetadata() {
        val formatted = DiagnosticProtocolConstants.formatPongResponse("Pixel|Tablet\nTest", 35)
        val parsed = DiagnosticProtocolConstants.parsePongResponse(formatted)
        assertNotNull(parsed)
        assertEquals("Pixel_Tablet_Test", parsed!!.deviceLabel)
        assertEquals(35, parsed.sdkInt)
    }

    @Test
    fun parsePong_rejectsInvalidPayloads() {
        assertNull(DiagnosticProtocolConstants.parsePongResponse("UNKNOWN|Pixel|35"))
        assertNull(DiagnosticProtocolConstants.parsePongResponse("TOUCHBRIDGE_DIAG_PONG_V1|Pixel|notAnInt"))
        assertNull(DiagnosticProtocolConstants.parsePongResponse("TOUCHBRIDGE_DIAG_PONG_V1|Pixel"))
    }

    @Test
    fun echoListenerAndProbe_verifyLoopbackReachability() = runBlocking {
        val diagnostic = LocalNetworkDiagnostic()
        val startedPort = CompletableDeferred<Int>()

        diagnostic.startEchoListener(
            scope = this,
            port = 0,
            onStarted = { port -> startedPort.complete(port) },
            onPingReceived = {},
            onStopped = { error ->
                if (!startedPort.isCompleted) {
                    startedPort.completeExceptionally(AssertionError(error ?: "Listener stopped early"))
                }
            },
        )

        try {
            val port = startedPort.await()
            val result = diagnostic.probePeer("127.0.0.1", port.toString())
            assertTrue("Expected loopback probe to succeed, got $result", result is ProbeResult.Success)
        } finally {
            diagnostic.stopEchoListener()
        }
    }
}
