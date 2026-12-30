package com.blinktap.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Range
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.blinktap.app.R
import com.blinktap.app.detection.BlinkAction
import com.blinktap.app.detection.BlinkAnalyzer
import com.blinktap.app.model.ConfigStore
import com.blinktap.app.model.TriggerMode
import com.blinktap.app.state.AppState
import com.blinktap.app.ui.MainActivity
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Foreground camera service that keeps front-camera blink detection active while
 * Geometry Dash (or any other app) is in the foreground.
 */
class BlinkMonitorService : LifecycleService() {

    private lateinit var configStore: ConfigStore
    private lateinit var overlayController: OverlayController
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var blinkAnalyzer: BlinkAnalyzer

    private var cameraProvider: ProcessCameraProvider? = null
    private var previewUseCase: Preview? = null
    private var analysisUseCase: ImageAnalysis? = null

    override fun onCreate() {
        super.onCreate()
        activeService = this
        configStore = ConfigStore(this)
        AppState.updateConfig(configStore.load())
        cameraExecutor = Executors.newSingleThreadExecutor()

        blinkAnalyzer = BlinkAnalyzer { action ->
            handleBlinkAction(action)
        }

        overlayController = OverlayController(
            context = this,
            configStore = configStore,
            onTogglePause = { togglePause() },
            onToggleMode = { toggleMode() },
            onToggleLock = { toggleLock() },
            onStopRequested = { stopSelf() }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                togglePause()
                return START_STICKY
            }
        }

        ensureNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        AppState.setMonitoringPaused(false)
        AppState.setServiceRunning(true)
        overlayController.show()
        startCamera()

        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlayController.onOrientationChanged()
    }

    override fun onDestroy() {
        TapAccessibilityService.instance?.forceReleaseHold()
        AppState.setServiceRunning(false)
        overlayController.hide()
        pendingSurfaceProvider = null
        previewUseCase?.setSurfaceProvider(null)
        cameraProvider?.unbindAll()
        blinkAnalyzer.close()
        cameraExecutor.shutdown()
        if (activeService === this) {
            activeService = null
        }
        super.onDestroy()
    }

    /** Optional hook so MainActivity can mirror the live camera preview while configuring. */
    fun attachPreview(surfaceProvider: Preview.SurfaceProvider?) {
        pendingSurfaceProvider = surfaceProvider
        val provider = cameraProvider ?: return
        bindUseCases(provider)
    }

    fun refreshOverlayAppearance() {
        if (::overlayController.isInitialized) {
            overlayController.refreshVisuals()
        }
    }

    fun resetDetectionState() {
        TapAccessibilityService.instance?.forceReleaseHold()
        if (::blinkAnalyzer.isInitialized) {
            blinkAnalyzer.resetState()
        }
        if (::overlayController.isInitialized) {
            overlayController.setTargetPressed(false)
        }
        updateNotification()
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
            cameraProvider = provider
            bindUseCases(provider)
        }, ContextCompat.getMainExecutor(this))
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun bindUseCases(provider: ProcessCameraProvider) {
        provider.unbindAll()

        val selector = CameraSelector.Builder()
            .requireLensFacing(CameraSelector.LENS_FACING_FRONT)
            .build()

        // Low analysis resolution = blazing-fast ML Kit inference (~15-25ms)
        val resolutionSelector = ResolutionSelector.Builder()
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(480, 360),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                )
            )
            .build()

        val analysisBuilder = ImageAnalysis.Builder()
            .setResolutionSelector(resolutionSelector)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)

        // Request steady 30-60fps AE range if supported by device hardware
        runCatching {
            val extender = Camera2Interop.Extender(analysisBuilder)
            extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                Range(30, 60)
            )
        }

        val analysis = analysisBuilder.build().also {
            it.setAnalyzer(cameraExecutor, blinkAnalyzer)
        }
        analysisUseCase = analysis

        val surfaceProvider = pendingSurfaceProvider
        if (surfaceProvider != null) {
            val preview = Preview.Builder()
                .setResolutionSelector(resolutionSelector)
                .build()
                .also { it.setSurfaceProvider(surfaceProvider) }
            previewUseCase = preview
            runCatching {
                provider.bindToLifecycle(this, selector, preview, analysis)
            }.onFailure {
                // Retry without preview if camera stream combo isn't supported
                previewUseCase = null
                runCatching { provider.bindToLifecycle(this, selector, analysis) }
            }
        } else {
            previewUseCase = null
            runCatching {
                provider.bindToLifecycle(this, selector, analysis)
            }
        }
    }

    private fun handleBlinkAction(action: BlinkAction) {
        val config = AppState.config.value
        val (x, y) = overlayController.getTargetScreenCoordinates()
        val tapService = TapAccessibilityService.instance

        when (action) {
            BlinkAction.TAP -> {
                overlayController.pulseTarget()
                if (config.hapticFeedback) vibratePulse()
                if (tapService != null) {
                    tapService.dispatchTap(x, y, config.tapDurationMs)
                } else {
                    // Still emit local event so the built-in CubeTestView responds in-app
                    AppState.notifyTapDown()
                }
            }
            BlinkAction.HOLD_START -> {
                overlayController.setTargetPressed(true)
                if (config.hapticFeedback) vibratePulse()
                if (tapService != null) {
                    tapService.startHold(x, y)
                } else {
                    AppState.notifyTapDown()
                }
            }
            BlinkAction.HOLD_END -> {
                overlayController.setTargetPressed(false)
                if (tapService != null) {
                    tapService.endHold()
                } else {
                    AppState.notifyTapUp()
                }
            }
            BlinkAction.NONE -> Unit
        }
    }

    private fun togglePause() {
        val newPaused = !AppState.monitoringPaused.value
        AppState.setMonitoringPaused(newPaused)
        if (newPaused) {
            blinkAnalyzer.resetState()
            TapAccessibilityService.instance?.forceReleaseHold()
            overlayController.setTargetPressed(false)
        }
        overlayController.refreshVisuals()
        updateNotification()
    }

    private fun toggleMode() {
        val current = AppState.config.value
        val nextMode = if (current.triggerMode == TriggerMode.TAP) {
            TriggerMode.HOLD
        } else {
            TriggerMode.TAP
        }
        TapAccessibilityService.instance?.forceReleaseHold()
        blinkAnalyzer.resetState()
        val updated = current.copy(triggerMode = nextMode)
        configStore.save(updated)
        AppState.updateConfig(updated)
        overlayController.refreshVisuals()
    }

    private fun toggleLock() {
        val newLocked = !AppState.targetLocked.value
        AppState.setTargetLocked(newLocked)
        overlayController.refreshVisuals()
    }

    private fun vibratePulse() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.vibrate(
                VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE)
            )
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BlinkMonitorService::class.java).setAction(ACTION_TOGGLE_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, BlinkMonitorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val paused = AppState.monitoringPaused.value
        val config = AppState.config.value
        val modeLabel = config.triggerMode.name
        val eyeLabel = when (config.eyeSelection) {
            com.blinktap.app.model.EyeSelection.BOTH -> "both eyes"
            com.blinktap.app.model.EyeSelection.LEFT -> "left eye"
            com.blinktap.app.model.EyeSelection.RIGHT -> "right eye"
        }
        val statusText = if (paused) {
            "Paused • Tap Resume to arm"
        } else {
            "Active ($modeLabel) • Blink $eyeLabel to tap"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_eye_status)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, if (paused) "Resume" else "Pause", pauseIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun updateNotification() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    companion object {
        const val ACTION_START = "com.blinktap.app.action.START"
        const val ACTION_STOP = "com.blinktap.app.action.STOP"
        const val ACTION_TOGGLE_PAUSE = "com.blinktap.app.action.TOGGLE_PAUSE"

        private const val CHANNEL_ID = "blinktap_monitor"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        var activeService: BlinkMonitorService? = null
            private set

        @Volatile
        private var pendingSurfaceProvider: Preview.SurfaceProvider? = null

        fun setPreviewSurfaceProvider(provider: Preview.SurfaceProvider?) {
            pendingSurfaceProvider = provider
            activeService?.attachPreview(provider)
        }
    }
}
