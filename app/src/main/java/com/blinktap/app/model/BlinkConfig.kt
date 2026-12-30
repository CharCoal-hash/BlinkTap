package com.blinktap.app.model

import android.content.Context
import android.content.SharedPreferences

/**
 * Defines how a detected both-eyes blink translates into screen input.
 *
 * - [TAP]: Fires a quick tap the instant both eyes close (ideal for Cube, UFO, Ball, Spider).
 * - [HOLD]: Presses down when both eyes close and releases when they open (ideal for Ship, Wave, Robot).
 */
enum class TriggerMode {
    TAP,
    HOLD
}

/**
 * Selects which eye(s) are monitored for blink/wink triggers.
 *
 * - [BOTH]: Requires both eyes closed together (rejects single-eye winks).
 * - [LEFT]: Tracks only the left eye (ignores right eye).
 * - [RIGHT]: Tracks only the right eye (ignores left eye).
 */
enum class EyeSelection {
    BOTH,
    LEFT,
    RIGHT
}

/**
 * Normalized screen position (0f..1f) for a single orientation so the target stays
 * aligned when switching between the portrait setup app and landscape Geometry Dash.
 */
data class NormalizedPoint(
    val x: Float,
    val y: Float
)

data class BlinkConfig(
    val triggerMode: TriggerMode = TriggerMode.TAP,
    /** Which eye(s) must close to trigger input. */
    val eyeSelection: EyeSelection = EyeSelection.BOTH,
    /** Eye-open probability at or below which an eye counts as closed. */
    val closeThreshold: Float = 0.38f,
    /** Extra margin above [closeThreshold] required to re-arm (hysteresis). */
    val hysteresisGap: Float = 0.18f,
    /** Consecutive closed frames needed to trigger (1 = lowest latency for Geometry Dash). */
    val confirmFrames: Int = 1,
    /** Minimum time between consecutive tap triggers in milliseconds. */
    val cooldownMs: Long = 70L,
    /** Touch duration for TAP mode in milliseconds. */
    val tapDurationMs: Long = 25L,
    /** If true, keeps a faint visual ring visible during play. */
    val showTargetWhileArmed: Boolean = true,
    /** Optional short vibration pulse when a blink triggers. */
    val hapticFeedback: Boolean = false,
    /** Normalized target spot for portrait orientation. */
    val portraitTarget: NormalizedPoint = NormalizedPoint(0.5f, 0.72f),
    /** Normalized target spot for landscape orientation (Geometry Dash default). */
    val landscapeTarget: NormalizedPoint = NormalizedPoint(0.75f, 0.55f),
    /** Last known saved screen position for the floating control pill (portrait). */
    val portraitPill: NormalizedPoint = NormalizedPoint(0.06f, 0.25f),
    /** Last known saved screen position for the floating control pill (landscape). */
    val landscapePill: NormalizedPoint = NormalizedPoint(0.04f, 0.08f)
) {
    val openThreshold: Float
        get() = (closeThreshold + hysteresisGap).coerceAtMost(0.95f)
}

class ConfigStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): BlinkConfig {
        val modeName = prefs.getString(KEY_MODE, TriggerMode.TAP.name)
        val mode = runCatching { TriggerMode.valueOf(modeName ?: TriggerMode.TAP.name) }
            .getOrDefault(TriggerMode.TAP)

        val eyeName = prefs.getString(KEY_EYE_SELECTION, EyeSelection.BOTH.name)
        val eyeSelection = runCatching { EyeSelection.valueOf(eyeName ?: EyeSelection.BOTH.name) }
            .getOrDefault(EyeSelection.BOTH)

        return BlinkConfig(
            triggerMode = mode,
            eyeSelection = eyeSelection,
            closeThreshold = prefs.getFloat(KEY_CLOSE_THRESHOLD, 0.38f).coerceIn(0.10f, 0.75f),
            hysteresisGap = prefs.getFloat(KEY_HYSTERESIS_GAP, 0.18f).coerceIn(0.05f, 0.45f),
            confirmFrames = prefs.getInt(KEY_CONFIRM_FRAMES, 1).coerceIn(1, 5),
            cooldownMs = prefs.getLong(KEY_COOLDOWN_MS, 70L).coerceIn(20L, 400L),
            tapDurationMs = prefs.getLong(KEY_TAP_DURATION_MS, 25L).coerceIn(10L, 120L),
            showTargetWhileArmed = prefs.getBoolean(KEY_SHOW_TARGET, true),
            hapticFeedback = prefs.getBoolean(KEY_HAPTIC, false),
            portraitTarget = NormalizedPoint(
                prefs.getFloat(KEY_TARGET_PX, 0.5f).coerceIn(0.02f, 0.98f),
                prefs.getFloat(KEY_TARGET_PY, 0.72f).coerceIn(0.02f, 0.98f)
            ),
            landscapeTarget = NormalizedPoint(
                prefs.getFloat(KEY_TARGET_LX, 0.75f).coerceIn(0.02f, 0.98f),
                prefs.getFloat(KEY_TARGET_LY, 0.55f).coerceIn(0.02f, 0.98f)
            ),
            portraitPill = NormalizedPoint(
                prefs.getFloat(KEY_PILL_PX, 0.06f).coerceIn(0.0f, 0.95f),
                prefs.getFloat(KEY_PILL_PY, 0.25f).coerceIn(0.0f, 0.95f)
            ),
            landscapePill = NormalizedPoint(
                prefs.getFloat(KEY_PILL_LX, 0.04f).coerceIn(0.0f, 0.95f),
                prefs.getFloat(KEY_PILL_LY, 0.08f).coerceIn(0.0f, 0.95f)
            )
        )
    }

    fun save(config: BlinkConfig) {
        prefs.edit()
            .putString(KEY_MODE, config.triggerMode.name)
            .putString(KEY_EYE_SELECTION, config.eyeSelection.name)
            .putFloat(KEY_CLOSE_THRESHOLD, config.closeThreshold)
            .putFloat(KEY_HYSTERESIS_GAP, config.hysteresisGap)
            .putInt(KEY_CONFIRM_FRAMES, config.confirmFrames)
            .putLong(KEY_COOLDOWN_MS, config.cooldownMs)
            .putLong(KEY_TAP_DURATION_MS, config.tapDurationMs)
            .putBoolean(KEY_SHOW_TARGET, config.showTargetWhileArmed)
            .putBoolean(KEY_HAPTIC, config.hapticFeedback)
            .putFloat(KEY_TARGET_PX, config.portraitTarget.x)
            .putFloat(KEY_TARGET_PY, config.portraitTarget.y)
            .putFloat(KEY_TARGET_LX, config.landscapeTarget.x)
            .putFloat(KEY_TARGET_LY, config.landscapeTarget.y)
            .putFloat(KEY_PILL_PX, config.portraitPill.x)
            .putFloat(KEY_PILL_PY, config.portraitPill.y)
            .putFloat(KEY_PILL_LX, config.landscapePill.x)
            .putFloat(KEY_PILL_LY, config.landscapePill.y)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "blinktap_config"
        private const val KEY_MODE = "trigger_mode"
        private const val KEY_EYE_SELECTION = "eye_selection"
        private const val KEY_CLOSE_THRESHOLD = "close_threshold"
        private const val KEY_HYSTERESIS_GAP = "hysteresis_gap"
        private const val KEY_CONFIRM_FRAMES = "confirm_frames"
        private const val KEY_COOLDOWN_MS = "cooldown_ms"
        private const val KEY_TAP_DURATION_MS = "tap_duration_ms"
        private const val KEY_SHOW_TARGET = "show_target"
        private const val KEY_HAPTIC = "haptic"
        private const val KEY_TARGET_PX = "target_px"
        private const val KEY_TARGET_PY = "target_py"
        private const val KEY_TARGET_LX = "target_lx"
        private const val KEY_TARGET_LY = "target_ly"
        private const val KEY_PILL_PX = "pill_px"
        private const val KEY_PILL_PY = "pill_py"
        private const val KEY_PILL_LX = "pill_lx"
        private const val KEY_PILL_LY = "pill_ly"
    }
}
