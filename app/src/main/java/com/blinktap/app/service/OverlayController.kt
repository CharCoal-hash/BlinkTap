package com.blinktap.app.service

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.blinktap.app.R
import com.blinktap.app.model.ConfigStore
import com.blinktap.app.model.NormalizedPoint
import com.blinktap.app.model.TriggerMode
import com.blinktap.app.state.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Manages two floating system-overlay windows:
 * 1. The **tap target crosshair** — draggable when unlocked, 100% click-through
 *    (`FLAG_NOT_TOUCHABLE`) when locked so `dispatchGesture` taps Geometry Dash underneath.
 * 2. The **mini control pill** — compact draggable toolbar to pause/resume, switch TAP/HOLD,
 *    lock/unlock the crosshair, or stop monitoring without leaving the game.
 */
class OverlayController(
    private val context: Context,
    private val configStore: ConfigStore,
    private val onTogglePause: () -> Unit,
    private val onToggleMode: () -> Unit,
    private val onToggleLock: () -> Unit,
    private val onStopRequested: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var targetView: View? = null
    private var targetRing: View? = null
    private var targetDot: View? = null
    private var targetParams: WindowManager.LayoutParams? = null

    private var pillView: View? = null
    private var statusDot: View? = null
    private var modeButton: TextView? = null
    private var pauseButton: ImageButton? = null
    private var lockButton: ImageButton? = null
    private var pillParams: WindowManager.LayoutParams? = null

    private var isShowing = false
    private var isPressed = false
    private var statusObserverJob: Job? = null

    private val targetSizePx: Int by lazy {
        (68 * context.resources.displayMetrics.density).toInt()
    }

    @SuppressLint("InflateParams")
    fun show() {
        if (isShowing) return
        mainHandler.post {
            if (isShowing) return@post
            val themedContext = ContextThemeWrapper(context, R.style.Theme_BlinkTap)
            val inflater = LayoutInflater.from(themedContext)

            // 1. Target crosshair overlay
            val tView = inflater.inflate(R.layout.overlay_target, null)
            targetView = tView
            targetRing = tView.findViewById(R.id.targetRing)
            targetDot = tView.findViewById(R.id.targetDot)

            val (screenW, screenH) = getScreenSize()
            val targetPoint = currentOrientationTarget()
            val tParams = createBaseOverlayParams(
                width = targetSizePx,
                height = targetSizePx,
                touchable = !AppState.targetLocked.value
            ).apply {
                x = (targetPoint.x * screenW - targetSizePx / 2f).toInt()
                    .coerceIn(0, (screenW - targetSizePx).coerceAtLeast(0))
                y = (targetPoint.y * screenH - targetSizePx / 2f).toInt()
                    .coerceIn(0, (screenH - targetSizePx).coerceAtLeast(0))
            }
            targetParams = tParams
            attachTargetDragListener(tView, tParams)
            runCatching { windowManager.addView(tView, tParams) }

            // 2. Floating mini control pill
            val pView = inflater.inflate(R.layout.overlay_controls, null)
            pillView = pView
            statusDot = pView.findViewById(R.id.pillStatusDot)
            modeButton = pView.findViewById(R.id.pillModeBtn)
            pauseButton = pView.findViewById(R.id.pillPauseBtn)
            lockButton = pView.findViewById(R.id.pillLockBtn)
            val closeBtn = pView.findViewById<ImageButton>(R.id.pillCloseBtn)
            val dragHandle = pView.findViewById<ImageView>(R.id.pillDragHandle)

            val pillPoint = currentOrientationPill()
            val pParams = createBaseOverlayParams(
                width = WindowManager.LayoutParams.WRAP_CONTENT,
                height = WindowManager.LayoutParams.WRAP_CONTENT,
                touchable = true
            ).apply {
                x = (pillPoint.x * screenW).toInt().coerceIn(0, (screenW - 200).coerceAtLeast(0))
                y = (pillPoint.y * screenH).toInt().coerceIn(0, (screenH - 120).coerceAtLeast(0))
            }
            pillParams = pParams

            pauseButton?.setOnClickListener { onTogglePause() }
            modeButton?.setOnClickListener { onToggleMode() }
            lockButton?.setOnClickListener { onToggleLock() }
            closeBtn.setOnClickListener { onStopRequested() }
            attachPillDragListener(dragHandle, pView, pParams)
            attachPillDragListener(pView, pView, pParams)

            runCatching { windowManager.addView(pView, pParams) }

            isShowing = true
            refreshVisuals()
            startObservingEyeStatus()
        }
    }

    fun hide() {
        mainHandler.post {
            statusObserverJob?.cancel()
            statusObserverJob = null
            targetView?.let { runCatching { windowManager.removeView(it) } }
            pillView?.let { runCatching { windowManager.removeView(it) } }
            targetView = null
            pillView = null
            isShowing = false
        }
    }

    fun destroy() {
        hide()
        scope.cancel()
    }

    fun onOrientationChanged() {
        mainHandler.post {
            if (!isShowing) return@post
            val (screenW, screenH) = getScreenSize()

            targetParams?.let { params ->
                val pt = currentOrientationTarget()
                params.x = (pt.x * screenW - targetSizePx / 2f).toInt()
                    .coerceIn(0, (screenW - targetSizePx).coerceAtLeast(0))
                params.y = (pt.y * screenH - targetSizePx / 2f).toInt()
                    .coerceIn(0, (screenH - targetSizePx).coerceAtLeast(0))
                targetView?.let { runCatching { windowManager.updateViewLayout(it, params) } }
            }

            pillParams?.let { params ->
                val pt = currentOrientationPill()
                params.x = (pt.x * screenW).toInt().coerceIn(0, (screenW - 200).coerceAtLeast(0))
                params.y = (pt.y * screenH).toInt().coerceIn(0, (screenH - 120).coerceAtLeast(0))
                pillView?.let { runCatching { windowManager.updateViewLayout(it, params) } }
            }
        }
    }

    fun refreshVisuals() {
        mainHandler.post {
            if (!isShowing) return@post
            val locked = AppState.targetLocked.value
            val paused = AppState.monitoringPaused.value
            val config = AppState.config.value

            // Update click-through flag on target crosshair
            targetParams?.let { params ->
                val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                params.flags = if (locked) {
                    baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                } else {
                    baseFlags
                }
                targetView?.let { runCatching { windowManager.updateViewLayout(it, params) } }
            }

            targetView?.alpha = when {
                !locked -> 1.0f
                config.showTargetWhileArmed -> if (paused) 0.35f else 0.65f
                else -> 0.0f
            }

            targetRing?.setBackgroundResource(
                when {
                    isPressed -> R.drawable.bg_target_ring_active
                    !locked -> R.drawable.bg_target_ring_unlocked
                    else -> R.drawable.bg_target_ring_locked
                }
            )

            modeButton?.text = if (config.triggerMode == TriggerMode.TAP) "TAP" else "HOLD"
            modeButton?.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (config.triggerMode == TriggerMode.TAP) R.color.accent_cyan else R.color.accent_magenta
                )
            )

            pauseButton?.setImageResource(
                if (paused) R.drawable.ic_play else R.drawable.ic_pause
            )
            lockButton?.setImageResource(
                if (locked) R.drawable.ic_lock else R.drawable.ic_move
            )
            lockButton?.setColorFilter(
                ContextCompat.getColor(
                    context,
                    if (locked) R.color.text_secondary else R.color.accent_amber
                )
            )
            updateStatusDot()
        }
    }

    /** Return exact raw screen coordinates (pixels) of the crosshair center. */
    fun getTargetScreenCoordinates(): Pair<Float, Float> {
        val params = targetParams
        if (params != null) {
            val centerX = params.x + targetSizePx / 2f
            val centerY = params.y + targetSizePx / 2f
            return centerX to centerY
        }
        val (screenW, screenH) = getScreenSize()
        val pt = currentOrientationTarget()
        return (pt.x * screenW) to (pt.y * screenH)
    }

    fun pulseTarget() {
        mainHandler.post {
            val view = targetView ?: return@post
            if (view.alpha == 0f) return@post
            targetRing?.setBackgroundResource(R.drawable.bg_target_ring_active)
            targetDot?.animate()?.scaleX(1.6f)?.scaleY(1.6f)?.setDuration(55L)
                ?.withEndAction {
                    targetDot?.animate()?.scaleX(1.0f)?.scaleY(1.0f)?.setDuration(90L)?.start()
                }?.start()
            mainHandler.postDelayed({
                if (!isPressed) {
                    val locked = AppState.targetLocked.value
                    targetRing?.setBackgroundResource(
                        if (locked) R.drawable.bg_target_ring_locked else R.drawable.bg_target_ring_unlocked
                    )
                }
            }, 120L)
        }
    }

    fun setTargetPressed(pressed: Boolean) {
        mainHandler.post {
            isPressed = pressed
            val locked = AppState.targetLocked.value
            targetRing?.setBackgroundResource(
                when {
                    pressed -> R.drawable.bg_target_ring_active
                    !locked -> R.drawable.bg_target_ring_unlocked
                    else -> R.drawable.bg_target_ring_locked
                }
            )
            val scale = if (pressed) 1.25f else 1.0f
            targetDot?.animate()?.scaleX(scale)?.scaleY(scale)?.setDuration(45L)?.start()
        }
    }

    private fun startObservingEyeStatus() {
        statusObserverJob?.cancel()
        statusObserverJob = scope.launch {
            AppState.eyeSnapshot.collectLatest {
                updateStatusDot()
            }
        }
    }

    private fun updateStatusDot() {
        val paused = AppState.monitoringPaused.value
        val snapshot = AppState.eyeSnapshot.value
        val drawableRes = when {
            paused -> R.drawable.bg_dot_gray
            !snapshot.faceDetected -> R.drawable.bg_dot_red
            snapshot.eyesClosed -> R.drawable.bg_dot_amber
            else -> R.drawable.bg_dot_green
        }
        statusDot?.setBackgroundResource(drawableRes)
    }

    private fun createBaseOverlayParams(
        width: Int,
        height: Int,
        touchable: Boolean
    ): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touchable) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }

        return WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTargetDragListener(view: View, params: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f

        view.setOnTouchListener { _, event ->
            if (AppState.targetLocked.value) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val (screenW, screenH) = getScreenSize()
                    params.x = (initialX + (event.rawX - touchStartX).toInt())
                        .coerceIn(0, (screenW - targetSizePx).coerceAtLeast(0))
                    params.y = (initialY + (event.rawY - touchStartY).toInt())
                        .coerceIn(0, (screenH - targetSizePx).coerceAtLeast(0))
                    runCatching { windowManager.updateViewLayout(view, params) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    saveCurrentTargetPosition(params)
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPillDragListener(
        handle: View,
        container: View,
        params: WindowManager.LayoutParams
    ) {
        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var moved = false

        handle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchStartX
                    val dy = event.rawY - touchStartY
                    if (!moved && (dx * dx + dy * dy) > 25f) {
                        moved = true
                    }
                    if (moved) {
                        val (screenW, screenH) = getScreenSize()
                        params.x = (initialX + dx.toInt())
                            .coerceIn(0, (screenW - container.width).coerceAtLeast(0))
                        params.y = (initialY + dy.toInt())
                            .coerceIn(0, (screenH - container.height).coerceAtLeast(0))
                        runCatching { windowManager.updateViewLayout(container, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        saveCurrentPillPosition(params)
                    }
                    moved
                }
                else -> false
            }
        }
    }

    private fun saveCurrentTargetPosition(params: WindowManager.LayoutParams) {
        val (screenW, screenH) = getScreenSize()
        if (screenW <= 0 || screenH <= 0) return
        val norm = NormalizedPoint(
            x = ((params.x + targetSizePx / 2f) / screenW).coerceIn(0.02f, 0.98f),
            y = ((params.y + targetSizePx / 2f) / screenH).coerceIn(0.02f, 0.98f)
        )
        val current = AppState.config.value
        val updated = if (isLandscape()) {
            current.copy(landscapeTarget = norm)
        } else {
            current.copy(portraitTarget = norm)
        }
        configStore.save(updated)
        AppState.updateConfig(updated)
    }

    private fun saveCurrentPillPosition(params: WindowManager.LayoutParams) {
        val (screenW, screenH) = getScreenSize()
        if (screenW <= 0 || screenH <= 0) return
        val norm = NormalizedPoint(
            x = (params.x.toFloat() / screenW).coerceIn(0.0f, 0.95f),
            y = (params.y.toFloat() / screenH).coerceIn(0.0f, 0.95f)
        )
        val current = AppState.config.value
        val updated = if (isLandscape()) {
            current.copy(landscapePill = norm)
        } else {
            current.copy(portraitPill = norm)
        }
        configStore.save(updated)
        AppState.updateConfig(updated)
    }

    private fun currentOrientationTarget(): NormalizedPoint {
        val config = AppState.config.value
        return if (isLandscape()) config.landscapeTarget else config.portraitTarget
    }

    private fun currentOrientationPill(): NormalizedPoint {
        val config = AppState.config.value
        return if (isLandscape()) config.landscapePill else config.portraitPill
    }

    private fun isLandscape(): Boolean {
        return context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    private fun getScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
    }
}
