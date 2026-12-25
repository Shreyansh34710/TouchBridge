package com.touchbridge.app.receiver.overlay

import org.junit.Assert.assertEquals
import org.junit.Test

class CursorOverlayClampingTest {

    @Test
    fun clampCursorCoordinates_clampsWithinDisplayBounds() {
        val clampedHigh = clampCursorCoordinates(
            x = 2000f,
            y = 3000f,
            displayWidthPx = 1200,
            displayHeightPx = 1920,
            cursorSizePx = 72,
        )
        assertEquals(1128f, clampedHigh.x, 0.001f)
        assertEquals(1848f, clampedHigh.y, 0.001f)

        val clampedLow = clampCursorCoordinates(
            x = -40f,
            y = -10f,
            displayWidthPx = 1200,
            displayHeightPx = 1920,
            cursorSizePx = 72,
        )
        assertEquals(0f, clampedLow.x, 0.001f)
        assertEquals(0f, clampedLow.y, 0.001f)
    }

    @Test
    fun clampCursorCoordinates_handlesNonFiniteAndSmallDisplay() {
        val nonFinite = clampCursorCoordinates(
            x = Float.NaN,
            y = Float.NEGATIVE_INFINITY,
            displayWidthPx = 800,
            displayHeightPx = 600,
            cursorSizePx = 48,
        )
        assertEquals(0f, nonFinite.x, 0.001f)
        assertEquals(0f, nonFinite.y, 0.001f)

        val tiny = clampCursorCoordinates(
            x = 50f,
            y = 50f,
            displayWidthPx = 20,
            displayHeightPx = 20,
            cursorSizePx = 48,
        )
        assertEquals(0f, tiny.x, 0.001f)
        assertEquals(0f, tiny.y, 0.001f)
    }
}
