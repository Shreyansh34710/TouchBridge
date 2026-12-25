package com.touchbridge.app.streaming.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureDimensionsTest {

    @Test
    fun computeCaptureDimensions_scalesTabletLandscapeTo720pRange() {
        val result = computeCaptureDimensions(displayWidth = 2560, displayHeight = 1600, maxLongSide = 1280)
        assertEquals(1280, result.width)
        assertEquals(800, result.height)
    }

    @Test
    fun computeCaptureDimensions_scalesTabletPortraitAndKeepsEven() {
        val result = computeCaptureDimensions(displayWidth = 1600, displayHeight = 2560, maxLongSide = 1280)
        assertEquals(800, result.width)
        assertEquals(1280, result.height)
    }

    @Test
    fun computeCaptureDimensions_doesNotUpscaleSmallDisplay() {
        val result = computeCaptureDimensions(displayWidth = 1080, displayHeight = 720, maxLongSide = 1280)
        assertEquals(1080, result.width)
        assertEquals(720, result.height)
        assertTrue(result.width % 2 == 0 && result.height % 2 == 0)
    }
}
