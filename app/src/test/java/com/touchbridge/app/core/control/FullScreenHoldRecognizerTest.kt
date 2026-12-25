package com.touchbridge.app.core.control

import com.touchbridge.app.core.streaming.computeAspectFitRect
import com.touchbridge.app.core.streaming.mapContainerTouchToNormalized
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FullScreenHoldRecognizerTest {

    @Test
    fun holdShorterThan10s_doesNotToggleAndDispatchesRemoteLongPressOnRelease() {
        val r = FullScreenHoldRecognizer()
        r.onDown(100f, 200f, nowMs = 0L)

        assertEquals(FullScreenHoldEvent.None, r.onTick(4_000L))
        assertEquals(0.4f, r.progress, 0.001f)
        assertEquals(FullScreenHoldEvent.None, r.onTick(9_999L))
        assertTrue(r.progress > 0.99f)

        val release = r.onUp(9_999L)
        assertEquals(FullScreenHoldEvent.RemoteLongPress(100f, 200f), release)
        assertEquals(0f, r.progress, 0.0001f)
    }

    @Test
    fun continuous10sHold_togglesOnceAndConsumesReleaseLocally() {
        val r = FullScreenHoldRecognizer()
        r.onDown(120f, 240f, nowMs = 1_000L)

        assertEquals(FullScreenHoldEvent.ToggleFullScreen, r.onTick(11_000L))
        // Holding far past 10s must NOT toggle a second time.
        assertEquals(FullScreenHoldEvent.None, r.onTick(21_500L))
        assertEquals(FullScreenHoldEvent.None, r.onTick(35_000L))
        assertEquals(0f, r.progress, 0.0001f)

        // Release must NOT dispatch remote tap or long press.
        assertEquals(FullScreenHoldEvent.None, r.onUp(35_000L))

        // Second continuous 10s hold toggles back cleanly.
        r.onDown(120f, 240f, nowMs = 40_000L)
        assertEquals(FullScreenHoldEvent.ToggleFullScreen, r.onTick(50_000L))
        assertEquals(FullScreenHoldEvent.None, r.onUp(50_200L))
    }

    @Test
    fun movementBeyondTouchSlop_cancelsPendingHoldAndClearsProgress() {
        val r = FullScreenHoldRecognizer(touchSlopPx = 24f)
        r.onDown(100f, 100f, nowMs = 0L)
        assertEquals(FullScreenHoldEvent.None, r.onTick(5_000L))
        assertEquals(0.5f, r.progress, 0.001f)

        // Move > 24px cancels timer and progress.
        assertEquals(FullScreenHoldEvent.None, r.onMove(140f, 100f, nowMs = 5_100L))
        assertEquals(0f, r.progress, 0.0001f)
        assertEquals(FullScreenHoldEvent.None, r.onTick(15_000L))
        assertEquals(FullScreenHoldEvent.None, r.onUp(15_100L))
    }

    @Test
    fun shortTapAndCancel_behaveCleanly() {
        val r = FullScreenHoldRecognizer()
        r.onDown(50f, 80f, nowMs = 0L)
        assertEquals(FullScreenHoldEvent.RemoteTap(50f, 80f), r.onUp(220L))

        r.onDown(50f, 80f, nowMs = 500L)
        r.onTick(6_000L)
        r.onCancel()
        assertEquals(0f, r.progress, 0.0001f)
        assertEquals(FullScreenHoldEvent.None, r.onUp(12_000L))
    }

    @Test
    fun aspectFitAndLetterboxTouchRejection_acrossOrientations() {
        // Portrait phone (576x1280) inside landscape tablet (1920x1200) -> pillarboxed
        val rect = computeAspectFitRect(1920f, 1200f, 576, 1280)
        assertEquals(1200f, rect.heightPx, 0.5f)
        assertEquals(540f, rect.widthPx, 0.5f)
        assertEquals(690f, rect.leftPx, 0.5f)

        // Touch in left pillarbox margin rejected
        assertNull(
            mapContainerTouchToNormalized(100f, 600f, 1920f, 1200f, 576, 1280, clampToEdge = false)
        )
        // Touch at exact center maps to (0.5, 0.5)
        val center = mapContainerTouchToNormalized(960f, 600f, 1920f, 1200f, 576, 1280, clampToEdge = false)
        assertEquals(0.5f, center!!.xNorm, 0.01f)
        assertEquals(0.5f, center.yNorm, 0.01f)
    }
}
