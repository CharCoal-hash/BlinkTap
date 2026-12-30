package com.blinktap.app.detection

import com.blinktap.app.model.BlinkConfig
import com.blinktap.app.model.EyeSelection
import com.blinktap.app.model.TriggerMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlinkDetectorTest {

    private val tapConfig = BlinkConfig(
        triggerMode = TriggerMode.TAP,
        closeThreshold = 0.38f,
        hysteresisGap = 0.18f, // openThreshold = 0.56f
        confirmFrames = 1,
        cooldownMs = 70L
    )

    private val holdConfig = tapConfig.copy(triggerMode = TriggerMode.HOLD)

    @Test
    fun tapMode_triggersImmediatelyWhenBothEyesClose() {
        val detector = BlinkDetector()

        assertEquals(BlinkAction.NONE, detector.processFrame(0.9f, 0.9f, 100L, tapConfig))
        assertEquals(BlinkAction.TAP, detector.processFrame(0.2f, 0.25f, 130L, tapConfig))
        assertTrue(detector.isClosed)

        // Staying closed does not re-trigger
        assertEquals(BlinkAction.NONE, detector.processFrame(0.1f, 0.1f, 160L, tapConfig))
        // Staying in hysteresis band does not reopen
        assertEquals(BlinkAction.NONE, detector.processFrame(0.45f, 0.45f, 200L, tapConfig))
        assertTrue(detector.isClosed)

        // Reopening above openThreshold re-arms without emitting another tap
        assertEquals(BlinkAction.NONE, detector.processFrame(0.75f, 0.80f, 230L, tapConfig))
        assertFalse(detector.isClosed)

        // Next blink after cooldown triggers cleanly
        assertEquals(BlinkAction.TAP, detector.processFrame(0.20f, 0.18f, 260L, tapConfig))
    }

    @Test
    fun singleEyeWink_doesNotTrigger() {
        val detector = BlinkDetector()

        assertEquals(BlinkAction.NONE, detector.processFrame(0.05f, 0.95f, 100L, tapConfig))
        assertEquals(BlinkAction.NONE, detector.processFrame(0.95f, 0.05f, 130L, tapConfig))
        assertFalse(detector.isClosed)
    }

    @Test
    fun tapMode_respectsCooldown() {
        val detector = BlinkDetector()

        assertEquals(BlinkAction.TAP, detector.processFrame(0.1f, 0.1f, 100L, tapConfig))
        assertEquals(BlinkAction.NONE, detector.processFrame(0.9f, 0.9f, 120L, tapConfig))
        // Only 40ms since last trigger (< 70ms cooldown)
        assertEquals(BlinkAction.NONE, detector.processFrame(0.1f, 0.1f, 140L, tapConfig))
        // Now 80ms since last trigger (>= 70ms cooldown)
        assertEquals(BlinkAction.TAP, detector.processFrame(0.1f, 0.1f, 180L, tapConfig))
    }

    @Test
    fun confirmFrames_filtersSingleFrameGlitch() {
        val detector = BlinkDetector()
        val cfg = tapConfig.copy(confirmFrames = 2)

        assertEquals(BlinkAction.NONE, detector.processFrame(0.2f, 0.2f, 100L, cfg))
        assertEquals(BlinkAction.NONE, detector.processFrame(0.8f, 0.8f, 130L, cfg))
        assertEquals(BlinkAction.NONE, detector.processFrame(0.2f, 0.2f, 160L, cfg))
        assertEquals(BlinkAction.TAP, detector.processFrame(0.15f, 0.2f, 190L, cfg))
    }

    @Test
    fun holdMode_pressesOnCloseAndReleasesOnOpen() {
        val detector = BlinkDetector()

        assertEquals(BlinkAction.NONE, detector.processFrame(0.9f, 0.9f, 100L, holdConfig))
        assertEquals(BlinkAction.HOLD_START, detector.processFrame(0.2f, 0.2f, 130L, holdConfig))
        assertEquals(BlinkAction.NONE, detector.processFrame(0.1f, 0.1f, 200L, holdConfig))
        assertEquals(BlinkAction.HOLD_END, detector.processFrame(0.7f, 0.8f, 250L, holdConfig))
        assertFalse(detector.isClosed)
    }

    @Test
    fun holdMode_releasesSafelyWhenFaceLost() {
        val detector = BlinkDetector(faceLostReleaseMs = 200L)

        assertEquals(BlinkAction.HOLD_START, detector.processFrame(0.2f, 0.2f, 1000L, holdConfig))
        // Brief 100ms drop keeps hold
        assertEquals(BlinkAction.NONE, detector.processFrame(null, null, 1100L, holdConfig))
        assertTrue(detector.isClosed)
        // Sustained 250ms drop forces release
        assertEquals(BlinkAction.HOLD_END, detector.processFrame(null, null, 1250L, holdConfig))
        assertFalse(detector.isClosed)
    }

    @Test
    fun holdMode_releasesSafelyAfterMaxHold() {
        val detector = BlinkDetector(maxHoldMs = 1000L)

        assertEquals(BlinkAction.HOLD_START, detector.processFrame(0.1f, 0.1f, 500L, holdConfig))
        assertEquals(BlinkAction.NONE, detector.processFrame(0.1f, 0.1f, 1400L, holdConfig))
        assertEquals(BlinkAction.HOLD_END, detector.processFrame(0.1f, 0.1f, 1500L, holdConfig))
        assertFalse(detector.isClosed)
    }

    @Test
    fun leftEyeOnly_tracksOnlyLeftEye() {
        val detector = BlinkDetector(faceLostReleaseMs = 200L)
        val cfg = holdConfig.copy(eyeSelection = EyeSelection.LEFT)

        // Right eye closing alone is ignored
        assertEquals(BlinkAction.NONE, detector.processFrame(0.9f, 0.05f, 100L, cfg))
        assertFalse(detector.isClosed)

        // Left eye closing triggers even if right eye stays open or is null
        assertEquals(BlinkAction.HOLD_START, detector.processFrame(0.1f, 0.95f, 150L, cfg))
        assertEquals(BlinkAction.NONE, detector.processFrame(0.1f, null, 400L, cfg))
        assertTrue(detector.isClosed)

        // Left eye opening releases even if right eye stays closed
        assertEquals(BlinkAction.HOLD_END, detector.processFrame(0.8f, 0.1f, 450L, cfg))
        assertFalse(detector.isClosed)
    }

    @Test
    fun rightEyeOnly_tracksOnlyRightEye() {
        val detector = BlinkDetector(faceLostReleaseMs = 200L)
        val cfg = tapConfig.copy(eyeSelection = EyeSelection.RIGHT)

        // Left eye closing alone is ignored
        assertEquals(BlinkAction.NONE, detector.processFrame(0.05f, 0.9f, 100L, cfg))
        assertFalse(detector.isClosed)

        // Right eye closing triggers even if left eye is null
        assertEquals(BlinkAction.TAP, detector.processFrame(null, 0.1f, 150L, cfg))
        assertTrue(detector.isClosed)

        // Right eye opening re-arms even if left eye stays closed
        assertEquals(BlinkAction.NONE, detector.processFrame(0.1f, 0.8f, 200L, cfg))
        assertFalse(detector.isClosed)

        // Missing right eye after hold triggers safety release in HOLD mode
        val holdRight = holdConfig.copy(eyeSelection = EyeSelection.RIGHT)
        assertEquals(BlinkAction.HOLD_START, detector.processFrame(0.9f, 0.1f, 300L, holdRight))
        assertEquals(BlinkAction.HOLD_END, detector.processFrame(0.9f, null, 550L, holdRight))
    }
}
