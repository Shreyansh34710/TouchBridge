package com.touchbridge.app.core.streaming

import com.touchbridge.app.core.model.StreamQualityPreset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class ScreenStreamCoreTest {

    @Test
    fun mediaFrameWire_roundTripsAndRejectsOutOfBoundsPayloads() {
        val sample = MediaFramePacket(
            widthPx = 1280,
            heightPx = 720,
            rotationDeg = 90,
            flags = MediaFrameWire.FLAG_CODEC_CONFIG or MediaFrameWire.FLAG_KEY_FRAME,
            ptsUs = 123_456_789L,
            payload = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1F),
        )
        val baos = ByteArrayOutputStream()
        MediaFrameWire.writePacket(DataOutputStream(baos), sample)
        val decoded = MediaFrameWire.readPacket(DataInputStream(ByteArrayInputStream(baos.toByteArray())))
        assertEquals(sample, decoded)
        assertArrayEquals(sample.payload, decoded.payload)

        // Corrupt magic header -> must throw
        val badMagic = baos.toByteArray().also { it[0] = 0x7F }
        var failedMagic = false
        try {
            MediaFrameWire.readPacket(DataInputStream(ByteArrayInputStream(badMagic)))
        } catch (_: IllegalStateException) {
            failedMagic = true
        }
        assertEquals(true, failedMagic)

        // Oversized payload > 2 MiB -> rejected at write time
        var failedSize = false
        try {
            MediaFrameWire.encodeHeader(
                sample.copy(payload = ByteArray(MediaFrameWire.MAX_FRAME_PAYLOAD_BYTES + 1)),
            )
        } catch (_: IllegalArgumentException) {
            failedSize = true
        }
        assertEquals(true, failedSize)
    }

    @Test
    fun viewportGeometry_mapsPortraitAndLandscapeVideoWithoutLetterboxErrors() {
        // Portrait 720x1280 inside wide 1000x1000 container -> pillarboxed horizontally
        val portRect = computeAspectFitRect(1000f, 1000f, 720, 1280)
        assertEquals(562.5f, portRect.widthPx, 0.5f)
        assertEquals(1000f, portRect.heightPx, 0.1f)
        assertEquals(218.75f, portRect.leftPx, 0.5f)

        // Tap inside left pillarbox should be ignored (null) when clampToEdge = false
        assertNull(mapContainerTouchToNormalized(50f, 500f, 1000f, 1000f, 720, 1280, clampToEdge = false))

        // Tap at exact center maps cleanly to (0.5, 0.5)
        val center = mapContainerTouchToNormalized(500f, 500f, 1000f, 1000f, 720, 1280)
        assertNotNull(center)
        assertEquals(0.5f, center!!.xNorm, 0.01f)
        assertEquals(0.5f, center.yNorm, 0.01f)

        // Landscape 1280x720 inside square 1000x1000 container -> letterboxed vertically
        val topLeftEdge = mapContainerTouchToNormalized(0f, 218.75f, 1000f, 1000f, 1280, 720, clampToEdge = true)
        assertNotNull(topLeftEdge)
        assertEquals(0f, topLeftEdge!!.xNorm, 0.01f)
        assertEquals(0f, topLeftEdge.yNorm, 0.01f)
    }

    @Test
    fun streamQualitySpecs_scaleEvenDimensionsCleanly() {
        assertEquals(720 to 1600, scaleEvenStreamDimensions(720, 1600, StreamQualityPreset.HIGH_1080P.toStreamSpec().maxLongSidePx))
        assertEquals(576 to 1280, scaleEvenStreamDimensions(720, 1600, StreamQualityPreset.BALANCED_720P.toStreamSpec().maxLongSidePx))
        assertEquals(384 to 854, scaleEvenStreamDimensions(720, 1600, StreamQualityPreset.LOW_480P.toStreamSpec().maxLongSidePx))
    }
}
