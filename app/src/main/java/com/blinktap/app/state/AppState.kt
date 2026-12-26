package com.blinktap.app.state

import com.blinktap.app.model.BlinkConfig
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

data class EyeSnapshot(
    val faceDetected: Boolean = false,
    val leftEyeOpen: Float = 0f,
    val rightEyeOpen: Float = 0f,
    val eyesClosed: Boolean = false,
    val inferenceMs: Long = 0L,
    val fps: Int = 0
)

/**
 * In-process state bus shared between MainActivity, BlinkMonitorService,
 * OverlayController, and TapAccessibilityService.
 */
object AppState {
    private val _config = MutableStateFlow(BlinkConfig())
    val config: StateFlow<BlinkConfig> = _config.asStateFlow()

    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    private val _monitoringPaused = MutableStateFlow(false)
    val monitoringPaused: StateFlow<Boolean> = _monitoringPaused.asStateFlow()

    private val _targetLocked = MutableStateFlow(true)
    val targetLocked: StateFlow<Boolean> = _targetLocked.asStateFlow()

    private val _accessibilityConnected = MutableStateFlow(false)
    val accessibilityConnected: StateFlow<Boolean> = _accessibilityConnected.asStateFlow()

    private val _eyeSnapshot = MutableStateFlow(EyeSnapshot())
    val eyeSnapshot: StateFlow<EyeSnapshot> = _eyeSnapshot.asStateFlow()

    private val _blinkCount = MutableStateFlow(0)
    val blinkCount: StateFlow<Int> = _blinkCount.asStateFlow()

    private val _tapEvents = MutableSharedFlow<Boolean>(extraBufferCapacity = 16)
    /** Emits true on tap/press-down, false on hold release. */
    val tapEvents: SharedFlow<Boolean> = _tapEvents.asSharedFlow()

    fun updateConfig(newConfig: BlinkConfig) {
        _config.value = newConfig
    }

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
        if (!running) {
            _eyeSnapshot.value = EyeSnapshot()
        }
    }

    fun setMonitoringPaused(paused: Boolean) {
        _monitoringPaused.value = paused
    }

    fun setTargetLocked(locked: Boolean) {
        _targetLocked.value = locked
    }

    fun setAccessibilityConnected(connected: Boolean) {
        _accessibilityConnected.value = connected
    }

    fun updateEyeSnapshot(snapshot: EyeSnapshot) {
        _eyeSnapshot.value = snapshot
    }

    fun notifyTapDown() {
        _blinkCount.value += 1
        _tapEvents.tryEmit(true)
    }

    fun notifyTapUp() {
        _tapEvents.tryEmit(false)
    }

    fun resetBlinkCount() {
        _blinkCount.value = 0
    }
}
