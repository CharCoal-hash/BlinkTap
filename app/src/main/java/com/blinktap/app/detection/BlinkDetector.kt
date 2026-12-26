package com.blinktap.app.detection

import com.blinktap.app.model.BlinkConfig
import com.blinktap.app.model.TriggerMode

enum class BlinkAction {
    NONE,
    /** Fire an immediate short tap (used in TAP mode). */
    TAP,
    /** Press and hold touch down (used in HOLD mode when both eyes close). */
    HOLD_START,
    /** Release active touch hold (used in HOLD mode when eyes open or face is lost). */
    HOLD_END
}

/**
 * Pure-Kotlin, ultra-low-latency blink detector tuned for Geometry Dash.
 *
 * Key design choices:
 * - Edge-triggered on eye CLOSE (fires immediately without waiting for eyes to reopen).
 * - Requires BOTH eyes below [BlinkConfig.closeThreshold] together so winks/shadows don't misfire.
 * - Uses hysteresis ([BlinkConfig.openThreshold]) to avoid jitter around a single threshold.
 * - Releases any active hold safely if face tracking drops or exceeds [maxHoldMs].
 */
class BlinkDetector(
    private val faceLostReleaseMs: Long = 250L,
    private val maxHoldMs: Long = 10_000L
) {
    private var eyesAreClosed: Boolean = false
    private var closedFrameCount: Int = 0
    private var lastTriggerMs: Long = Long.MIN_VALUE / 2
    private var holdStartMs: Long = 0L
    private var lastValidFaceMs: Long = 0L

    val isClosed: Boolean
        get() = eyesAreClosed

    fun reset() {
        eyesAreClosed = false
        closedFrameCount = 0
        holdStartMs = 0L
        lastValidFaceMs = 0L
    }

    /**
     * Process a single camera frame's eye-open probabilities.
     *
     * @param leftEyeOpen Left eye open probability in `0f..1f`, or `null` if unavailable.
     * @param rightEyeOpen Right eye open probability in `0f..1f`, or `null` if unavailable.
     * @param timestampMs Monotonic timestamp in milliseconds.
     * @param config Current sensitivity and trigger mode settings.
     */
    fun processFrame(
        leftEyeOpen: Float?,
        rightEyeOpen: Float?,
        timestampMs: Long,
        config: BlinkConfig
    ): BlinkAction {
        if (leftEyeOpen == null || rightEyeOpen == null) {
            closedFrameCount = 0
            if (eyesAreClosed && lastValidFaceMs > 0L &&
                timestampMs - lastValidFaceMs >= faceLostReleaseMs
            ) {
                eyesAreClosed = false
                holdStartMs = 0L
                return if (config.triggerMode == TriggerMode.HOLD) {
                    BlinkAction.HOLD_END
                } else {
                    BlinkAction.NONE
                }
            }
            return BlinkAction.NONE
        }

        lastValidFaceMs = timestampMs
        val closeThreshold = config.closeThreshold
        val openThreshold = config.openThreshold

        val bothClosed = leftEyeOpen <= closeThreshold && rightEyeOpen <= closeThreshold
        val bothOpen = leftEyeOpen >= openThreshold && rightEyeOpen >= openThreshold

        if (!eyesAreClosed) {
            if (bothClosed) {
                closedFrameCount++
                if (closedFrameCount >= config.confirmFrames) {
                    val cooldownElapsed = (timestampMs - lastTriggerMs) >= config.cooldownMs
                    if (config.triggerMode == TriggerMode.HOLD || cooldownElapsed) {
                        eyesAreClosed = true
                        closedFrameCount = 0
                        lastTriggerMs = timestampMs
                        return if (config.triggerMode == TriggerMode.HOLD) {
                            holdStartMs = timestampMs
                            BlinkAction.HOLD_START
                        } else {
                            BlinkAction.TAP
                        }
                    }
                }
            } else {
                closedFrameCount = 0
            }
            return BlinkAction.NONE
        } else {
            // Safety release so a touch can never stay stuck indefinitely in HOLD mode.
            if (config.triggerMode == TriggerMode.HOLD &&
                holdStartMs > 0L &&
                timestampMs - holdStartMs >= maxHoldMs
            ) {
                eyesAreClosed = false
                holdStartMs = 0L
                return BlinkAction.HOLD_END
            }

            if (bothOpen) {
                eyesAreClosed = false
                closedFrameCount = 0
                holdStartMs = 0L
                return if (config.triggerMode == TriggerMode.HOLD) {
                    BlinkAction.HOLD_END
                } else {
                    BlinkAction.NONE
                }
            }
            return BlinkAction.NONE
        }
    }
}
