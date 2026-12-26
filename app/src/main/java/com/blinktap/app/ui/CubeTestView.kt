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
 * Miniature Geometry Dash-style jumping cube so the user can test blink latency
 * and Tap/Hold feel directly inside BlinkTap before launching the game.
 */
class CubeTestView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var cubeY = 0f
    private var velocityY = 0f
    private var rotationDeg = 0f
    private var isHolding = false
    private var isHoldMode = false
    private var lastFrameNs = 0L
    private var flashAlpha = 0f
    private var animating = false

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.bg_surface_elevated)
    }
    private val groundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_cyan)
        strokeWidth = 3f * resources.displayMetrics.density
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x2294A3B8
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val cubePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_magenta)
    }
    private val cubeInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.bg_root)
    }
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private val tickRunnable = object : Runnable {
        override fun run() {
            val nowNs = System.nanoTime()
            val dt = if (lastFrameNs == 0L) 0.016f else {
                ((nowNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            }
            lastFrameNs = nowNs

            val maxHeight = (height - groundOffsetPx() - cubeSizePx() - paddingPx()).coerceAtLeast(10f)
            if (isHoldMode && isHolding) {
                // Ship-like upward thrust while eyes remain closed
                velocityY += 1650f * dt
            } else {
                velocityY -= 2100f * dt
            }
            cubeY += velocityY * dt

            if (cubeY <= 0f) {
                cubeY = 0f
                velocityY = 0f
                rotationDeg = snapRotation(rotationDeg)
            } else if (cubeY >= maxHeight) {
                cubeY = maxHeight
                if (velocityY > 0f) velocityY = 0f
            } else {
                rotationDeg += (if (isHoldMode) 140f else 420f) * dt
            }

            if (flashAlpha > 0f) {
                flashAlpha = (flashAlpha - dt * 3.5f).coerceAtLeast(0f)
            }

            invalidate()
            if (cubeY > 0f || isHolding || flashAlpha > 0f) {
                postOnAnimation(this)
            } else {
                animating = false
                lastFrameNs = 0L
            }
        }
    }

    fun triggerDown(holdMode: Boolean) {
        isHoldMode = holdMode
        isHolding = holdMode
        flashAlpha = 0.55f
        if (!holdMode) {
            // Crisp Geometry Dash cube jump impulse
            if (cubeY < cubeSizePx() * 0.65f) {
                velocityY = 670f * resources.displayMetrics.density * 0.52f
            }
        }
        startLoopIfNeeded()
    }

    fun triggerUp() {
        isHolding = false
        startLoopIfNeeded()
    }

    private fun startLoopIfNeeded() {
        if (!animating) {
            animating = true
            lastFrameNs = System.nanoTime()
            postOnAnimation(tickRunnable)
        }
    }

    private fun snapRotation(angle: Float): Float {
        return (Math.round(angle / 90f) * 90f) % 360f
    }

    private fun cubeSizePx(): Float = 28f * resources.displayMetrics.density
    private fun groundOffsetPx(): Float = 18f * resources.displayMetrics.density
    private fun paddingPx(): Float = 10f * resources.displayMetrics.density

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val r = 12f * resources.displayMetrics.density

        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, bgPaint)

        if (flashAlpha > 0f) {
            flashPaint.color = ((flashAlpha * 140).toInt() shl 24) or 0x0022D3EE
            canvas.drawRoundRect(rect, r, r, flashPaint)
        }

        val groundY = h - groundOffsetPx()
        // Subtle background grid lines
        val step = 28f * resources.displayMetrics.density
        var gx = step
        while (gx < w) {
            canvas.drawLine(gx, 0f, gx, groundY, gridPaint)
            gx += step
        }
        canvas.drawLine(0f, groundY, w, groundY, groundPaint)

        val size = cubeSizePx()
        val cx = w * 0.28f
        val bottomY = groundY - cubeY
        val cy = bottomY - size / 2f

        canvas.save()
        canvas.rotate(rotationDeg, cx, cy)
        cubePaint.color = ContextCompat.getColor(
            context,
            if (isHolding) R.color.accent_green else R.color.accent_magenta
        )
        rect.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        canvas.drawRoundRect(rect, size * 0.14f, size * 0.14f, cubePaint)

        // Tiny GD-style face inside the cube
        val eye = size * 0.16f
        canvas.drawRect(cx - size * 0.24f, cy - size * 0.20f, cx - size * 0.24f + eye, cy - size * 0.20f + eye, cubeInnerPaint)
        canvas.drawRect(cx + size * 0.08f, cy - size * 0.20f, cx + size * 0.08f + eye, cy - size * 0.20f + eye, cubeInnerPaint)
        canvas.drawRect(cx - size * 0.24f, cy + size * 0.08f, cx + size * 0.24f, cy + size * 0.18f, cubeInnerPaint)
        canvas.restore()
    }
}
