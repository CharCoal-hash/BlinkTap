package com.blinktap.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import com.blinktap.app.state.AppState

/**
 * AccessibilityService responsible for injecting low-latency taps and continuous hold
 * strokes at the user-selected screen coordinates (even over Geometry Dash).
 */
class TapAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    // Hold gesture state (accessed only on mainHandler thread)
    private var isHolding = false
    private var pendingRelease = false
    private var gestureInFlight = false
    private var activeStroke: GestureDescription.StrokeDescription? = null
    private var holdX = 0f
    private var holdY = 0f

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        AppState.setAccessibilityConnected(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Not needed — we only dispatch gestures.
    }

    override fun onInterrupt() {
        forceReleaseHold()
    }

    override fun onDestroy() {
        forceReleaseHold()
        if (instance === this) {
            instance = null
        }
        AppState.setAccessibilityConnected(false)
        super.onDestroy()
    }

    /** Fire a crisp single tap at raw screen pixel coordinates ([x], [y]). */
    fun dispatchTap(x: Float, y: Float, durationMs: Long) {
        mainHandler.post {
            val safeDuration = durationMs.coerceIn(10L, 120L)
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, safeDuration)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, null, null)
            AppState.notifyTapDown()
        }
    }

    /** Begin holding touch down at raw screen pixel coordinates ([x], [y]). */
    fun startHold(x: Float, y: Float) {
        mainHandler.post {
            if (isHolding) return@post
            holdX = x
            holdY = y
            isHolding = true
            pendingRelease = false
            AppState.notifyTapDown()

            if (!gestureInFlight) {
                dispatchHoldStroke(initial = true, shouldContinue = true)
            }
        }
    }

    /** Release the currently held touch as soon as the current short stroke segment completes. */
    fun endHold() {
        mainHandler.post {
            if (!isHolding) return@post
            pendingRelease = true
            if (!gestureInFlight) {
                finishHoldCleanly()
            }
        }
    }

    /** Immediately clear any active hold (e.g., on pause, stop, or service destroy). */
    fun forceReleaseHold() {
        mainHandler.post {
            if (!isHolding && activeStroke == null) return@post
            pendingRelease = true
            if (!gestureInFlight) {
                finishHoldCleanly()
            }
        }
    }

    private fun dispatchHoldStroke(initial: Boolean, shouldContinue: Boolean) {
        val path = Path().apply { moveTo(holdX, holdY) }
        val duration = if (shouldContinue) HOLD_CHUNK_MS else RELEASE_DURATION_MS

        val stroke = if (initial || activeStroke == null) {
            GestureDescription.StrokeDescription(path, 0L, duration, shouldContinue)
        } else {
            activeStroke!!.continueStroke(path, 0L, duration, shouldContinue)
        }

        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        gestureInFlight = true

        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    gestureInFlight = false
                    activeStroke = if (shouldContinue) gestureDescription?.getStroke(0) else null

                    if (shouldContinue) {
                        if (pendingRelease || !isHolding) {
                            dispatchHoldStroke(initial = false, shouldContinue = false)
                        } else {
                            dispatchHoldStroke(initial = false, shouldContinue = true)
                        }
                    } else {
                        resetHoldState()
                        AppState.notifyTapUp()
                    }
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    gestureInFlight = false
                    resetHoldState()
                    AppState.notifyTapUp()
                }
            },
            mainHandler
        )

        if (!dispatched) {
            gestureInFlight = false
            resetHoldState()
            AppState.notifyTapUp()
        }
    }

    private fun finishHoldCleanly() {
        if (activeStroke != null) {
            dispatchHoldStroke(initial = false, shouldContinue = false)
        } else {
            resetHoldState()
            AppState.notifyTapUp()
        }
    }

    private fun resetHoldState() {
        isHolding = false
        pendingRelease = false
        activeStroke = null
    }

    companion object {
        /** Short continuation chunk keeps hold-to-release latency very snappy for GD Ship/Wave. */
        private const val HOLD_CHUNK_MS = 55L
        private const val RELEASE_DURATION_MS = 12L

        @Volatile
        var instance: TapAccessibilityService? = null
            private set
    }
}
