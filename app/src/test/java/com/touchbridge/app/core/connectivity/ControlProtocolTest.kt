package com.touchbridge.app.core.connectivity

import com.touchbridge.app.core.model.StreamQualityPreset
import com.touchbridge.app.core.streaming.StreamControlAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlProtocolTest {

    @Test
    fun allM2Messages_roundTripCleanly() {
        val samples = listOf(
            ControlMessage.PairRequest("pid-1234", "Galaxy A07", "CONTROLLER", "nonce-1", "hmac-1"),
            ControlMessage.PairResult("pid-1234", approved = true, sessionId = "sess-1", deviceName = "Galaxy Tab A8"),
            ControlMessage.SessionInit("Galaxy A07", "CONTROLLER", "sn-1"),
            ControlMessage.SessionAck(accepted = true, sessionId = "sess-2", deviceName = "Galaxy Tab A8", role = "RECEIVER"),
            ControlMessage.CapabilityNegotiation("Galaxy A07", "CONTROLLER", 5_000L, 12_000L, false, false, false),
            ControlMessage.Ping(seq = 42L, sentAtEpochMs = 1_700_000_000L),
            ControlMessage.Pong(seq = 42L, echoSentAtEpochMs = 1_700_000_000L, respondedAtEpochMs = 1_700_000_020L),
            ControlMessage.SessionStatus("AWAITING_APPROVAL", "Verify code"),
            ControlMessage.Disconnect("User ended", revoked = true),
            ControlMessage.Error(ProtocolErrorCode.PEER_REVOKED, "Revoked"),
            ControlMessage.CapabilityNegotiation("Galaxy A07", "CONTROLLER", 5_000L, 12_000L, true, true, true),
            ControlMessage.RemoteInputRequest(seq = 14L, action = RemoteInputAction.MOVE_ABSOLUTE, xNorm = 0.35f, yNorm = 0.65f, clientTimestampMs = 113L),
            ControlMessage.RemoteInputRequest(seq = 15L, action = RemoteInputAction.TAP_AT, xNorm = 0.5f, yNorm = 0.25f, clientTimestampMs = 114L),
            ControlMessage.RemoteInputRequest(seq = 16L, action = RemoteInputAction.LONG_PRESS_AT, xNorm = 0.4f, yNorm = 0.8f, durationMs = 700L, clientTimestampMs = 115L),
            ControlMessage.RemoteInputRequest(seq = 17L, action = RemoteInputAction.DRAG_START_AT, xNorm = 0.1f, yNorm = 0.9f, clientTimestampMs = 116L),
            ControlMessage.RemoteInputRequest(seq = 18L, action = RemoteInputAction.TEXT_INPUT, textPayload = "Hello TouchBridge", clientTimestampMs = 117L),
            ControlMessage.RemoteInputRequest(seq = 19L, action = RemoteInputAction.VOLUME_UP, clientTimestampMs = 118L),
            ControlMessage.RemoteInputRequest(seq = 20L, action = RemoteInputAction.MEDIA_PLAY_PAUSE, clientTimestampMs = 119L),
            ControlMessage.FileOffer("xfer-1", "report.pdf", 4096L, "a".repeat(64), FileTransferDirection.PUSH),
            ControlMessage.FileResponse("xfer-1", accepted = true, filePort = 51000, fileToken = "ftok-1"),
            ControlMessage.FileStatus("xfer-1", FileTransferControlState.COMPLETED, bytesTransferred = 4096L, sha256Verified = true, reason = "OK"),
            ControlMessage.StreamControl(action = StreamControlAction.START, qualityPreset = StreamQualityPreset.BALANCED_720P),
            ControlMessage.StreamState(
                active = true,
                consentPending = false,
                mediaPort = 54321,
                streamToken = "tok-abc-123",
                widthPx = 720,
                heightPx = 1280,
                rotationDeg = 0,
                fpsLimit = 60,
                bitrateBps = 4_500_000,
                qualityPreset = StreamQualityPreset.BALANCED_720P,
                reason = "Live stream active",
            ),
            ControlMessage.RemoteControlState(
                authorized = true,
                accessibilityReady = true,
                screenInteractive = true,
                cursorVisible = true,
                displayWidthPx = 1200,
                displayHeightPx = 1920,
                cursorXNorm = 0.25f,
                cursorYNorm = 0.75f,
                reason = "Owner authorized remote control",
            ),
            ControlMessage.RemoteInputRequest(seq = 1L, action = RemoteInputAction.MOVE, dxNorm = 0.05f, dyNorm = -0.02f, clientTimestampMs = 100L),
            ControlMessage.RemoteInputRequest(seq = 2L, action = RemoteInputAction.TAP, clientTimestampMs = 101L),
            ControlMessage.RemoteInputRequest(seq = 3L, action = RemoteInputAction.DOUBLE_TAP, clientTimestampMs = 102L),
            ControlMessage.RemoteInputRequest(seq = 4L, action = RemoteInputAction.LONG_PRESS, durationMs = 650L, clientTimestampMs = 103L),
            ControlMessage.RemoteInputRequest(seq = 5L, action = RemoteInputAction.DRAG_START, clientTimestampMs = 104L),
            ControlMessage.RemoteInputRequest(seq = 6L, action = RemoteInputAction.DRAG_MOVE, dxNorm = 0.1f, dyNorm = 0.1f, clientTimestampMs = 105L),
            ControlMessage.RemoteInputRequest(seq = 7L, action = RemoteInputAction.DRAG_END, clientTimestampMs = 106L),
            ControlMessage.RemoteInputRequest(seq = 8L, action = RemoteInputAction.SWIPE, swipeDir = RemoteSwipeDirection.LEFT, durationMs = 240L, clientTimestampMs = 107L),
            ControlMessage.RemoteInputRequest(seq = 9L, action = RemoteInputAction.SCROLL, scrollDxNorm = 0f, scrollDyNorm = -0.35f, clientTimestampMs = 108L),
            ControlMessage.RemoteInputRequest(seq = 10L, action = RemoteInputAction.NAV_BACK, clientTimestampMs = 109L),
            ControlMessage.RemoteInputRequest(seq = 11L, action = RemoteInputAction.NAV_HOME, clientTimestampMs = 110L),
            ControlMessage.RemoteInputRequest(seq = 12L, action = RemoteInputAction.NAV_RECENTS, clientTimestampMs = 111L),
            ControlMessage.RemoteInputRequest(seq = 13L, action = RemoteInputAction.CANCEL, clientTimestampMs = 112L),
            ControlMessage.RemoteInputAck(seq = 2L, action = "TAP", executed = true, echoClientTimestampMs = 101L, serverProcessedAtMs = 120L),
        )

        samples.forEach { msg ->
            val encoded = ControlProtocol.encode(msg)
            val decoded = ControlProtocol.decode(encoded)
            assertTrue("Expected valid decode for ${msg.type}", decoded is ControlDecodeResult.Valid)
            assertEquals(msg, (decoded as ControlDecodeResult.Valid).message)
        }
    }

    @Test
    fun decode_rejectsMalformedOversizedUnknownAndUnsupportedCapabilities() {
        assertTrue(ControlProtocol.decode("") is ControlDecodeResult.Invalid)
        assertTrue(ControlProtocol.decode("{not-json") is ControlDecodeResult.Invalid)

        val oversized = "x".repeat(ControlProtocolConstants.MAX_MESSAGE_BYTES + 1)
        val oversizeResult = ControlProtocol.decode(oversized) as ControlDecodeResult.Invalid
        assertEquals(ProtocolErrorCode.OVERSIZED_MESSAGE, oversizeResult.errorCode)

        val wrongVersion = """{"protocolVersion":99,"type":"PING","seq":1,"sentAtEpochMs":10}"""
        val versionResult = ControlProtocol.decode(wrongVersion) as ControlDecodeResult.Invalid
        assertEquals(ProtocolErrorCode.UNSUPPORTED_VERSION, versionResult.errorCode)

        val unknownType = """{"protocolVersion":1,"type":"EXEC_SHELL","reason":"ls"}"""
        val unknownResult = ControlProtocol.decode(unknownType) as ControlDecodeResult.Invalid
        assertEquals(ProtocolErrorCode.UNSUPPORTED_MESSAGE_TYPE, unknownResult.errorCode)

        val unknownField = """{"protocolVersion":1,"type":"PING","seq":1,"sentAtEpochMs":10,"extra":true}"""
        val extraResult = ControlProtocol.decode(unknownField) as ControlDecodeResult.Invalid
        assertEquals(ProtocolErrorCode.MALFORMED_MESSAGE, extraResult.errorCode)

        assertFalse(ControlProtocol.decode("""{"protocolVersion":1,"type":"SESSION_ACK","accepted":true}""") is ControlDecodeResult.Valid)

        // Malformed / out-of-bounds M5 file transfer & touch commands must fail closed
        assertTrue(ControlProtocol.decode("""{"protocolVersion":1,"type":"REMOTE_INPUT_REQUEST","seq":1,"action":"TAP_AT","xNorm":1.2,"yNorm":0.5,"clientTimestampMs":10}""") is ControlDecodeResult.Invalid)
        assertTrue(ControlProtocol.decode("""{"protocolVersion":1,"type":"REMOTE_INPUT_REQUEST","seq":1,"action":"TEXT_INPUT","textPayload":"   ","clientTimestampMs":10}""") is ControlDecodeResult.Invalid)
        assertTrue(ControlProtocol.decode("""{"protocolVersion":1,"type":"FILE_OFFER","transferId":"x1","fileName":"a.bin","sizeBytes":100,"sha256Hex":"bad","direction":"PUSH"}""") is ControlDecodeResult.Invalid)
        assertEquals("secret.txt", ControlProtocol.sanitizeFileName("../../etc/secret.txt"))

        // Malformed / out-of-bounds M4 stream commands must fail closed
        assertTrue(ControlProtocol.decode("""{"protocolVersion":1,"type":"STREAM_CONTROL","action":"RECORD_SCREEN"}""") is ControlDecodeResult.Invalid)
        assertTrue(ControlProtocol.decode("""{"protocolVersion":1,"type":"STREAM_STATE","active":true,"mediaPort":0}""") is ControlDecodeResult.Invalid)
        assertTrue(ControlProtocol.decode("""{"protocolVersion":1,"type":"STREAM_STATE","active":false,"rotationDeg":45}""") is ControlDecodeResult.Invalid)

        // Malformed / out-of-bounds M3 commands must be rejected strictly
        assertTrue(ControlProtocol.decode("""{"protocolVersion":1,"type":"REMOTE_INPUT_REQUEST","seq":0,"action":"TAP","clientTimestampMs":10}""") is ControlDecodeResult.Invalid)
        assertTrue(ControlProtocol.decode("""{"protocolVersion":1,"type":"REMOTE_INPUT_REQUEST","seq":1,"action":"MOVE","dxNorm":2.5,"dyNorm":0.0,"clientTimestampMs":10}""") is ControlDecodeResult.Invalid)
        assertTrue(ControlProtocol.decode("""{"protocolVersion":1,"type":"REMOTE_INPUT_REQUEST","seq":1,"action":"SCROLL","scrollDxNorm":0.0,"scrollDyNorm":0.0,"clientTimestampMs":10}""") is ControlDecodeResult.Invalid)
        assertTrue(ControlProtocol.decode("""{"protocolVersion":1,"type":"REMOTE_INPUT_REQUEST","seq":1,"action":"LONG_PRESS","durationMs":100,"clientTimestampMs":10}""") is ControlDecodeResult.Invalid)
        assertTrue(ControlProtocol.decode("""{"protocolVersion":1,"type":"REMOTE_INPUT_REQUEST","seq":1,"action":"SWIPE","swipeDir":"DIAGONAL","clientTimestampMs":10}""") is ControlDecodeResult.Invalid)
        assertTrue(ControlProtocol.decode("""{"protocolVersion":1,"type":"REMOTE_CONTROL_STATE","authorized":true,"accessibilityReady":true,"cursorXNorm":1.5}""") is ControlDecodeResult.Invalid)
    }
}
