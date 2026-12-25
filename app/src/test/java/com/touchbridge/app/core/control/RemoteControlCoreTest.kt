package com.touchbridge.app.core.control

import com.touchbridge.app.core.connectivity.ControlMessage
import com.touchbridge.app.core.connectivity.ProtocolErrorCode
import com.touchbridge.app.core.connectivity.RemoteInputAction
import com.touchbridge.app.core.connectivity.RemoteSwipeDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteControlCoreTest {

    @Test
    fun cursorGeometry_clampsInsetsSensitivityRotationAndSwipeBounds() {
        val portrait = DisplayInsetsBounds(widthPx = 720, heightPx = 1600, insetTopPx = 64, insetBottomPx = 96)
        val clampedNeg = CursorGeometry.clampHotspot(-50f, -10f, portrait)
        assertEquals(0f, clampedNeg.x, 0.01f)
        assertEquals(64f, clampedNeg.y, 0.01f)

        val clampedMax = CursorGeometry.clampHotspot(1500f, 1900f, portrait)
        assertEquals(719f, clampedMax.x, 0.01f)
        assertEquals(1503f, clampedMax.y, 0.01f)

        // Sensitivity scales relative deltas accurately
        val slow = CursorGeometry.applyNormalizedDelta(360f, 800f, 0.1f, 0.1f, portrait, sensitivityMultiplier = 0.5f)
        val fast = CursorGeometry.applyNormalizedDelta(360f, 800f, 0.1f, 0.1f, portrait, sensitivityMultiplier = 2.0f)
        assertTrue(fast.x - 360f > (slow.x - 360f) * 3.5f)

        // Rotation remaps normalized coordinates safely into landscape insets
        val norm = CursorGeometry.normalizeHotspot(719f, 1503f, portrait)
        val landscape = DisplayInsetsBounds(widthPx = 1600, heightPx = 720, insetLeftPx = 48, insetTopPx = 32, insetBottomPx = 48)
        val rotated = CursorGeometry.denormalizeHotspot(norm.x, norm.y, landscape)
        assertTrue(rotated.x in landscape.usableLeftPx..landscape.usableRightPx)
        assertTrue(rotated.y in landscape.usableTopPx..landscape.usableBottomPx)

        // Swipe & scroll stay inside gesture-safe inset area
        val swipeLeft = CursorGeometry.computeSwipeEndpoints(20f, 700f, RemoteSwipeDirection.LEFT, portrait)
        assertTrue(swipeLeft.startX > swipeLeft.endX)
        assertTrue(swipeLeft.endX >= 24f)

        val scrollDown = CursorGeometry.computeScrollEndpoints(360f, 1500f, 0f, -0.5f, portrait)
        assertTrue(scrollDown.startY > scrollDown.endY)
        assertTrue(scrollDown.endY >= 64f)
    }

    @Test
    fun remoteInputCoordinator_enforcesAuthMonotonicSeqCoalescingRateLimitAndCancelFlush() {
        var nowMs = 10_000L
        val coord = RemoteInputCoordinator(
            clockMs = { nowMs },
            maxCommandsPerSec = 25,
            maxDiscreteQueueSize = 4,
        )
        coord.updateRuntimeReadiness(accessibilityReady = true, screenInteractive = true)

        // Pairing alone must NOT grant remote input authorization
        val tapBeforeAuth = ControlMessage.RemoteInputRequest(seq = 1L, action = RemoteInputAction.TAP, clientTimestampMs = nowMs)
        val beforeRes = coord.submit(tapBeforeAuth) as InputSubmitOutcome.Rejected
        assertEquals(ProtocolErrorCode.REMOTE_CONTROL_NOT_AUTHORIZED, beforeRes.code)

        // Enable authorization explicitly
        coord.setAuthorization(true)

        // High-frequency MOVE updates coalesce cleanly into single pending move
        assertTrue(coord.submit(ControlMessage.RemoteInputRequest(seq = 1L, action = RemoteInputAction.MOVE, dxNorm = 0.05f, dyNorm = 0.02f, clientTimestampMs = nowMs)) is InputSubmitOutcome.EnqueuedMove)
        assertTrue(coord.submit(ControlMessage.RemoteInputRequest(seq = 2L, action = RemoteInputAction.MOVE, dxNorm = 0.03f, dyNorm = -0.01f, clientTimestampMs = nowMs + 5)) is InputSubmitOutcome.EnqueuedMove)

        // Stale or duplicate seq rejected immediately
        val staleRes = coord.submit(ControlMessage.RemoteInputRequest(seq = 2L, action = RemoteInputAction.TAP, clientTimestampMs = nowMs + 6)) as InputSubmitOutcome.Rejected
        assertEquals(ProtocolErrorCode.STALE_OR_DUPLICATE_INPUT, staleRes.code)

        // Discrete gestures preserve strict FIFO order even alongside coalesced MOVE
        assertTrue(coord.submit(ControlMessage.RemoteInputRequest(seq = 3L, action = RemoteInputAction.TAP, clientTimestampMs = nowMs + 7)) is InputSubmitOutcome.EnqueuedDiscrete)
        assertTrue(coord.submit(ControlMessage.RemoteInputRequest(seq = 4L, action = RemoteInputAction.NAV_BACK, clientTimestampMs = nowMs + 8)) is InputSubmitOutcome.EnqueuedDiscrete)

        val b1 = coord.drainNext()
        assertNotNull(b1?.move)
        assertEquals(0.08f, b1!!.move!!.dxNorm, 0.0001f)
        assertEquals(0.01f, b1.move!!.dyNorm, 0.0001f)
        assertEquals(RemoteInputAction.TAP, b1.discrete?.action)

        val b2 = coord.drainNext()
        assertNull(b2?.move)
        assertEquals(RemoteInputAction.NAV_BACK, b2?.discrete?.action)

        // Discrete queue cap enforced cleanly (queue max = 4)
        for (s in 5L..8L) {
            assertTrue(coord.submit(ControlMessage.RemoteInputRequest(seq = s, action = RemoteInputAction.TAP, clientTimestampMs = nowMs + s)) is InputSubmitOutcome.EnqueuedDiscrete)
        }
        val overflowRes = coord.submit(ControlMessage.RemoteInputRequest(seq = 9L, action = RemoteInputAction.TAP, clientTimestampMs = nowMs + 9)) as InputSubmitOutcome.Rejected
        assertEquals(ProtocolErrorCode.REMOTE_INPUT_RATE_LIMITED, overflowRes.code)

        // CANCEL bypasses queue/rate limits and flushes all pending gestures immediately
        val cancelRes = coord.submit(ControlMessage.RemoteInputRequest(seq = 10L, action = RemoteInputAction.CANCEL, clientTimestampMs = nowMs + 10)) as InputSubmitOutcome.CancelledAll
        assertEquals(4, cancelRes.clearedDiscreteCount)
        assertEquals(0, coord.queueDepth())
        assertNull(coord.drainNext())

        // Losing screen interactive / Accessibility / Authorization immediately clears auth & queue
        assertTrue(coord.submit(ControlMessage.RemoteInputRequest(seq = 11L, action = RemoteInputAction.TAP, clientTimestampMs = nowMs + 11)) is InputSubmitOutcome.EnqueuedDiscrete)
        assertTrue(coord.updateRuntimeReadiness(accessibilityReady = true, screenInteractive = false))
        assertFalse(coord.isAuthorized())
        assertEquals(0, coord.queueDepth())

        // Re-grant & verify resetForNewSession prevents silent authorization on reconnect
        coord.updateRuntimeReadiness(accessibilityReady = true, screenInteractive = true)
        coord.setAuthorization(true)
        assertTrue(coord.isAuthorized())
        coord.resetForNewSession()
        assertFalse(coord.isAuthorized())
    }
}
