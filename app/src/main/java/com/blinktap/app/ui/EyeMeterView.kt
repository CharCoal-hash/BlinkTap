package com.blinktap.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.blinktap.app.R

/**
 * Custom progress bar that displays live eye-open probability (0..100%)
 * alongside the active Close (amber) and Open/Hysteresis (cyan) threshold markers.
 */
class EyeMeterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var value: Float = 0f
    private var closeThreshold: Float = 0.38f
    private var openThreshold: Float = 0.56f
    private var faceDetected: Boolean = false
    private var isClosedState: Boolean = false

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.bg_surface_elevated)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val closeMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_amber)
        strokeWidth = 3f * resources.displayMetrics.density
    }
    private val openMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_cyan)
        strokeWidth = 2f * resources.displayMetrics.density
    }
    private val rect = RectF()

    fun update(
        probability: Float,
        closeThresh: Float,
        openThresh: Float,
        detected: Boolean,
        eyesClosed: Boolean
    ) {
        value = probability.coerceIn(0f, 1f)
        closeThreshold = closeThresh.coerceIn(0.05f, 0.95f)
        openThreshold = openThresh.coerceIn(0.05f, 0.98f)
        faceDetected = detected
        isClosedState = eyesClosed
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val radius = h / 2f

        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, radius, radius, trackPaint)

        if (faceDetected && value > 0.01f) {
            fillPaint.color = when {
                isClosedState -> ContextCompat.getColor(context, R.color.accent_amber)
                value <= closeThreshold -> ContextCompat.getColor(context, R.color.accent_magenta)
                else -> ContextCompat.getColor(context, R.color.accent_green)
            }
            rect.set(0f, 0f, w * value, h)
            canvas.drawRoundRect(rect, radius, radius, fillPaint)
        }

        val closeX = w * closeThreshold
        canvas.drawLine(closeX, 0f, closeX, h, closeMarkerPaint)

        val openX = w * openThreshold
        canvas.drawLine(openX, h * 0.15f, openX, h * 0.85f, openMarkerPaint)
    }
}
