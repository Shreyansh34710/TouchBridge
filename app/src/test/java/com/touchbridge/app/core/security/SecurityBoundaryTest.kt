package com.touchbridge.app.core.security

import com.touchbridge.app.core.connectivity.ControlDecodeResult
import com.touchbridge.app.core.connectivity.ControlMessage
import com.touchbridge.app.core.connectivity.ControlProtocol
import com.touchbridge.app.core.connectivity.ControlProtocolConstants
import com.touchbridge.app.core.connectivity.ProtocolErrorCode
import com.touchbridge.app.core.connectivity.RemoteInputAction
import com.touchbridge.app.core.control.InputSubmitOutcome
import com.touchbridge.app.core.control.RemoteInputCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityBoundaryTest {

    @Test
    fun sanitizeFileName_andProtocol_blockTraversalOversizeAndMalformedTransfer() {
        assertEquals("payload.bin", ControlProtocol.sanitizeFileName("../../../sdcard/payload.bin"))
        assertEquals("file.txt", ControlProtocol.sanitizeFileName("..\\..\\Windows\\file.txt"))
        assertEquals("", ControlProtocol.sanitizeFileName(".."))

        val overMax = ControlProtocolConstants.MAX_FILE_SIZE_BYTES + 1L
        val overRes = ControlProtocol.decode(
            """{"protocolVersion":1,"type":"FILE_OFFER","transferId":"t1","fileName":"big.iso","sizeBytes":$overMax,"sha256Hex":"${"a".repeat(64)}","direction":"PUSH"}""",
        ) as ControlDecodeResult.Invalid
        assertEquals(ProtocolErrorCode.MALFORMED_MESSAGE, overRes.errorCode)

        val badSha = ControlProtocol.decode(
            """{"protocolVersion":1,"type":"FILE_OFFER","transferId":"t1","fileName":"a.bin","sizeBytes":10,"sha256Hex":"nothex","direction":"PUSH"}""",
        ) as ControlDecodeResult.Invalid
        assertEquals(ProtocolErrorCode.MALFORMED_MESSAGE, badSha.errorCode)

        val activeStreamZeroPort = ControlProtocol.decode(
            """{"protocolVersion":1,"type":"STREAM_STATE","active":true,"mediaPort":0,"streamToken":"tok"}""",
        ) as ControlDecodeResult.Invalid
        assertEquals(ProtocolErrorCode.MALFORMED_MESSAGE, activeStreamZeroPort.errorCode)
    }

    @Test
    fun remoteInputCoordinator_gatesM5ActionsBehindAuthAccessibilityAndScreenLock() {
        val coord = RemoteInputCoordinator(clockMs = { 1_000L })
        coord.updateRuntimeReadiness(accessibilityReady = true, screenInteractive = true)

        val m5Actions = listOf(
            ControlMessage.RemoteInputRequest(1L, RemoteInputAction.TAP_AT, xNorm = 0.5f, yNorm = 0.5f, clientTimestampMs = 1L),
            ControlMessage.RemoteInputRequest(2L, RemoteInputAction.TEXT_INPUT, textPayload = "hi", clientTimestampMs = 2L),
            ControlMessage.RemoteInputRequest(3L, RemoteInputAction.VOLUME_UP, clientTimestampMs = 3L),
            ControlMessage.RemoteInputRequest(4L, RemoteInputAction.MEDIA_PLAY_PAUSE, clientTimestampMs = 4L),
        )

        // Rejected before explicit authorization
        val preAuth = coord.submit(m5Actions[0]) as InputSubmitOutcome.Rejected
        assertEquals(ProtocolErrorCode.REMOTE_CONTROL_NOT_AUTHORIZED, preAuth.code)

        // Authorized allows M5 discrete queue, then screen lock revokes & purges immediately
        coord.setAuthorization(true)
        assertTrue(coord.submit(m5Actions[0]) is InputSubmitOutcome.EnqueuedDiscrete)
        assertTrue(coord.submit(m5Actions[1]) is InputSubmitOutcome.EnqueuedDiscrete)
        assertEquals(2, coord.queueDepth())

        assertTrue(coord.updateRuntimeReadiness(accessibilityReady = true, screenInteractive = false))
        assertFalse(coord.isAuthorized())
        assertEquals(0, coord.queueDepth())

        val lockedReject = coord.submit(m5Actions[2]) as InputSubmitOutcome.Rejected
        assertEquals(ProtocolErrorCode.REMOTE_CONTROL_NOT_AUTHORIZED, lockedReject.code)
    }
}
