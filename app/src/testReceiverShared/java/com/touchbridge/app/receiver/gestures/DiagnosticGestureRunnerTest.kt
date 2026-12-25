package com.touchbridge.app.receiver.gestures

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticGestureRunnerTest {

    @Test
    fun validatePoint_acceptsCoordinatesWithinBounds() {
        val result = DiagnosticGestureRunner.validatePoint(
            x = 540f,
            y = 960f,
            maxWidth = 1080f,
            maxHeight = 2400f,
        )
        assertTrue(result.isValid)
    }

    @Test
    fun validatePoint_rejectsNegativeAndNonFiniteCoordinates() {
        assertFalse(DiagnosticGestureRunner.validatePoint(-1f, 100f, 1080f, 2400f).isValid)
        assertFalse(DiagnosticGestureRunner.validatePoint(100f, -0.5f, 1080f, 2400f).isValid)
        assertFalse(DiagnosticGestureRunner.validatePoint(Float.NaN, 100f, 1080f, 2400f).isValid)
        assertFalse(DiagnosticGestureRunner.validatePoint(100f, Float.POSITIVE_INFINITY, 1080f, 2400f).isValid)
    }

    @Test
    fun validatePoint_rejectsCoordinatesOutsideDisplayBounds() {
        assertFalse(DiagnosticGestureRunner.validatePoint(1081f, 100f, 1080f, 2400f).isValid)
        assertFalse(DiagnosticGestureRunner.validatePoint(100f, 2401f, 1080f, 2400f).isValid)
    }

    @Test
    fun validateDuration_enforcesAllowedRange() {
        assertTrue(DiagnosticGestureRunner.validateDuration(1L).isValid)
        assertTrue(DiagnosticGestureRunner.validateDuration(350L).isValid)
        assertTrue(DiagnosticGestureRunner.validateDuration(10_000L).isValid)
        assertFalse(DiagnosticGestureRunner.validateDuration(0L).isValid)
        assertFalse(DiagnosticGestureRunner.validateDuration(-50L).isValid)
        assertFalse(DiagnosticGestureRunner.validateDuration(10_001L).isValid)
    }
}
