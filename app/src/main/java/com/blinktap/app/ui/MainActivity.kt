package com.blinktap.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.blinktap.app.R
import com.blinktap.app.databinding.ActivityMainBinding
import com.blinktap.app.model.BlinkConfig
import com.blinktap.app.model.ConfigStore
import com.blinktap.app.model.EyeSelection
import com.blinktap.app.model.TriggerMode
import com.blinktap.app.service.BlinkMonitorService
import com.blinktap.app.service.TapAccessibilityService
import com.blinktap.app.state.AppState
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.roundToLong

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var configStore: ConfigStore
    private var suppressSliderCallbacks = false

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            refreshPermissionIndicators()
            if (!granted) {
                Toast.makeText(this, "Camera permission is required for blink detection", Toast.LENGTH_SHORT).show()
            }
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            // Optional on Android 13+; proceed regardless.
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        configStore = ConfigStore(this)
        val initialConfig = configStore.load()
        AppState.updateConfig(initialConfig)

        bindControls(initialConfig)
        observeState()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            binding.root.post {
                runCatching {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (AppState.serviceRunning.value) {
            BlinkMonitorService.setPreviewSurfaceProvider(binding.previewView.surfaceProvider)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionIndicators()
    }

    override fun onStop() {
        BlinkMonitorService.setPreviewSurfaceProvider(null)
        super.onStop()
    }

    private fun bindControls(config: BlinkConfig) {
        applyConfigToViews(config)

        binding.btnToggleService.setOnClickListener {
            if (AppState.serviceRunning.value) {
                stopMonitorService()
            } else {
                startMonitorServiceIfReady()
            }
        }

        binding.btnUnlockTarget.setOnClickListener {
            val unlocked = AppState.targetLocked.value
            AppState.setTargetLocked(!unlocked)
            BlinkMonitorService.activeService?.refreshOverlayAppearance()
            updateActionButtons()
        }

        binding.btnPauseOverlay.setOnClickListener {
            if (!AppState.serviceRunning.value) return@setOnClickListener
            startService(
                Intent(this, BlinkMonitorService::class.java)
                    .setAction(BlinkMonitorService.ACTION_TOGGLE_PAUSE)
            )
        }

        binding.btnPermCamera.setOnClickListener {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }

        binding.btnPermOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        binding.btnPermAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(
                this,
                "Find \"BlinkTap Gesture Service\" and toggle it ON",
                Toast.LENGTH_LONG
            ).show()
        }

        binding.modeToggleGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || suppressSliderCallbacks) return@addOnButtonCheckedListener
            val newMode = if (checkedId == R.id.btnModeHold) TriggerMode.HOLD else TriggerMode.TAP
            BlinkMonitorService.activeService?.resetDetectionState()
            updateConfig { copy(triggerMode = newMode) }
            BlinkMonitorService.activeService?.refreshOverlayAppearance()
        }

        binding.eyeSelectionToggleGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || suppressSliderCallbacks) return@addOnButtonCheckedListener
            val selection = when (checkedId) {
                R.id.btnEyeLeft -> EyeSelection.LEFT
                R.id.btnEyeRight -> EyeSelection.RIGHT
                else -> EyeSelection.BOTH
            }
            updateConfig { copy(eyeSelection = selection) }
            applyEyeRowDimming(selection)
            BlinkMonitorService.activeService?.resetDetectionState()
        }

        binding.sliderCloseThreshold.addOnChangeListener { _, value, fromUser ->
            binding.tvCloseThreshold.text = "${value.roundToInt()}%"
            if (fromUser && !suppressSliderCallbacks) {
                updateConfig { copy(closeThreshold = value / 100f) }
            }
        }

        binding.sliderHysteresis.addOnChangeListener { _, value, fromUser ->
            binding.tvHysteresis.text = "+${value.roundToInt()}%"
            if (fromUser && !suppressSliderCallbacks) {
                updateConfig { copy(hysteresisGap = value / 100f) }
            }
        }

        binding.sliderConfirmFrames.addOnChangeListener { _, value, fromUser ->
            val frames = value.roundToInt()
            binding.tvConfirmFrames.text = if (frames == 1) "1 frame" else "$frames frames"
            if (fromUser && !suppressSliderCallbacks) {
                updateConfig { copy(confirmFrames = frames) }
            }
        }

        binding.sliderCooldown.addOnChangeListener { _, value, fromUser ->
            val ms = value.roundToLong()
            binding.tvCooldown.text = "$ms ms"
            if (fromUser && !suppressSliderCallbacks) {
                updateConfig { copy(cooldownMs = ms) }
            }
        }

        binding.sliderTapDuration.addOnChangeListener { _, value, fromUser ->
            val ms = value.roundToLong()
            binding.tvTapDuration.text = "$ms ms"
            if (fromUser && !suppressSliderCallbacks) {
                updateConfig { copy(tapDurationMs = ms) }
            }
        }

        binding.switchShowTarget.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressSliderCallbacks) {
                updateConfig { copy(showTargetWhileArmed = isChecked) }
                BlinkMonitorService.activeService?.refreshOverlayAppearance()
            }
        }

        binding.switchHaptic.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressSliderCallbacks) {
                updateConfig { copy(hapticFeedback = isChecked) }
            }
        }
    }

    private fun applyEyeRowDimming(selection: EyeSelection) {
        binding.rowLeftEye.alpha = if (selection == EyeSelection.RIGHT) 0.35f else 1.0f
        binding.rowRightEye.alpha = if (selection == EyeSelection.LEFT) 0.35f else 1.0f
    }

    private fun applyConfigToViews(config: BlinkConfig) {
        suppressSliderCallbacks = true
        binding.modeToggleGroup.check(
            if (config.triggerMode == TriggerMode.HOLD) R.id.btnModeHold else R.id.btnModeTap
        )
        binding.eyeSelectionToggleGroup.check(
            when (config.eyeSelection) {
                EyeSelection.LEFT -> R.id.btnEyeLeft
                EyeSelection.RIGHT -> R.id.btnEyeRight
                EyeSelection.BOTH -> R.id.btnEyeBoth
            }
        )
        applyEyeRowDimming(config.eyeSelection)

        binding.sliderCloseThreshold.value = (config.closeThreshold * 100f).roundToInt().toFloat()
            .coerceIn(10f, 75f)
        binding.tvCloseThreshold.text = "${(config.closeThreshold * 100f).roundToInt()}%"

        binding.sliderHysteresis.value = (config.hysteresisGap * 100f).roundToInt().toFloat()
            .coerceIn(5f, 40f)
        binding.tvHysteresis.text = "+${(config.hysteresisGap * 100f).roundToInt()}%"

        binding.sliderConfirmFrames.value = config.confirmFrames.toFloat().coerceIn(1f, 4f)
        binding.tvConfirmFrames.text =
            if (config.confirmFrames == 1) "1 frame" else "${config.confirmFrames} frames"

        binding.sliderCooldown.value = config.cooldownMs.toFloat().coerceIn(20f, 250f)
        binding.tvCooldown.text = "${config.cooldownMs} ms"

        binding.sliderTapDuration.value = config.tapDurationMs.toFloat().coerceIn(10f, 100f)
        binding.tvTapDuration.text = "${config.tapDurationMs} ms"

        binding.switchShowTarget.isChecked = config.showTargetWhileArmed
        binding.switchHaptic.isChecked = config.hapticFeedback
        suppressSliderCallbacks = false
    }

    private fun updateConfig(transform: BlinkConfig.() -> BlinkConfig) {
        val updated = AppState.config.value.transform()
        configStore.save(updated)
        AppState.updateConfig(updated)
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AppState.serviceRunning.collectLatest { running ->
                        updateActionButtons()
                        if (running) {
                            BlinkMonitorService.setPreviewSurfaceProvider(binding.previewView.surfaceProvider)
                        } else {
                            BlinkMonitorService.setPreviewSurfaceProvider(null)
                        }
                    }
                }
                launch {
                    AppState.monitoringPaused.collectLatest { updateActionButtons() }
                }
                launch {
                    AppState.targetLocked.collectLatest { updateActionButtons() }
                }
                launch {
                    AppState.accessibilityConnected.collectLatest { refreshPermissionIndicators() }
                }
                launch {
                    AppState.config.collectLatest { cfg ->
                        val checked = if (cfg.triggerMode == TriggerMode.HOLD) {
                            R.id.btnModeHold
                        } else {
                            R.id.btnModeTap
                        }
                        if (binding.modeToggleGroup.checkedButtonId != checked) {
                            suppressSliderCallbacks = true
                            binding.modeToggleGroup.check(checked)
                            suppressSliderCallbacks = false
                        }
                        val eyeChecked = when (cfg.eyeSelection) {
                            EyeSelection.LEFT -> R.id.btnEyeLeft
                            EyeSelection.RIGHT -> R.id.btnEyeRight
                            EyeSelection.BOTH -> R.id.btnEyeBoth
                        }
                        if (binding.eyeSelectionToggleGroup.checkedButtonId != eyeChecked) {
                            suppressSliderCallbacks = true
                            binding.eyeSelectionToggleGroup.check(eyeChecked)
                            suppressSliderCallbacks = false
                        }
                        applyEyeRowDimming(cfg.eyeSelection)
                    }
                }
                launch {
                    AppState.eyeSnapshot.collectLatest { snap ->
                        val cfg = AppState.config.value
                        binding.meterLeftEye.update(
                            probability = snap.leftEyeOpen,
                            closeThresh = cfg.closeThreshold,
                            openThresh = cfg.openThreshold,
                            detected = snap.faceDetected,
                            eyesClosed = snap.eyesClosed && cfg.eyeSelection != EyeSelection.RIGHT
                        )
                        binding.meterRightEye.update(
                            probability = snap.rightEyeOpen,
                            closeThresh = cfg.closeThreshold,
                            openThresh = cfg.openThreshold,
                            detected = snap.faceDetected,
                            eyesClosed = snap.eyesClosed && cfg.eyeSelection != EyeSelection.LEFT
                        )
                        binding.tvLeftEye.text =
                            if (snap.faceDetected) "${(snap.leftEyeOpen * 100f).roundToInt()}%" else "--%"
                        binding.tvRightEye.text =
                            if (snap.faceDetected) "${(snap.rightEyeOpen * 100f).roundToInt()}%" else "--%"
                        binding.tvStats.text =
                            if (AppState.serviceRunning.value) "${snap.fps} fps • ${snap.inferenceMs} ms"
                            else "-- fps • -- ms"
                        val trackingLabel = when (cfg.eyeSelection) {
                            EyeSelection.BOTH -> "Tracking both eyes"
                            EyeSelection.LEFT -> "Tracking left eye"
                            EyeSelection.RIGHT -> "Tracking right eye"
                        }
                        binding.tvFaceState.text = when {
                            !AppState.serviceRunning.value -> "Tap Start Overlay to begin"
                            AppState.monitoringPaused.value -> "Paused"
                            !snap.faceDetected -> "No face detected"
                            snap.eyesClosed -> "BLINK DETECTED!"
                            else -> trackingLabel
                        }
                        binding.tvFaceState.setTextColor(
                            ContextCompat.getColor(
                                this@MainActivity,
                                when {
                                    !AppState.serviceRunning.value || AppState.monitoringPaused.value -> R.color.text_muted
                                    !snap.faceDetected -> R.color.accent_red
                                    snap.eyesClosed -> R.color.accent_amber
                                    else -> R.color.accent_green
                                }
                            )
                        )
                    }
                }
                launch {
                    AppState.blinkCount.collectLatest { count ->
                        binding.tvBlinkCount.text = "Blinks: $count"
                    }
                }
                launch {
                    AppState.tapEvents.collect { isDown ->
                        val isHold = AppState.config.value.triggerMode == TriggerMode.HOLD
                        if (isDown) {
                            binding.cubeTestView.triggerDown(isHold)
                        } else {
                            binding.cubeTestView.triggerUp()
                        }
                    }
                }
            }
        }
    }

    private fun updateActionButtons() {
        val running = AppState.serviceRunning.value
        val paused = AppState.monitoringPaused.value
        val locked = AppState.targetLocked.value

        binding.btnToggleService.text = if (running) "STOP OVERLAY" else "START OVERLAY"
        binding.btnToggleService.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(
                this,
                if (running) R.color.accent_red else R.color.accent_cyan
            )
        )

        binding.statusBadge.text = when {
            !running -> "STOPPED"
            paused -> "PAUSED"
            else -> "LIVE"
        }
        binding.statusBadge.setTextColor(
            ContextCompat.getColor(
                this,
                when {
                    !running -> R.color.text_muted
                    paused -> R.color.accent_amber
                    else -> R.color.accent_green
                }
            )
        )

        binding.btnUnlockTarget.text = if (locked) "Move Target Spot" else "Lock Target Spot"
        binding.btnPauseOverlay.isEnabled = running
        binding.btnPauseOverlay.text = if (paused) "Resume Detection" else "Pause Detection"
    }

    private fun refreshPermissionIndicators() {
        val hasCamera = hasCameraPermission()
        val hasOverlay = Settings.canDrawOverlays(this)
        val hasAccessibility = TapAccessibilityService.instance != null

        binding.ivPermCamera.setColorFilter(
            ContextCompat.getColor(this, if (hasCamera) R.color.accent_green else R.color.text_muted)
        )
        binding.btnPermCamera.text = if (hasCamera) "OK" else "Grant"
        binding.btnPermCamera.isEnabled = !hasCamera

        binding.ivPermOverlay.setColorFilter(
            ContextCompat.getColor(this, if (hasOverlay) R.color.accent_green else R.color.text_muted)
        )
        binding.btnPermOverlay.text = if (hasOverlay) "OK" else "Enable"

        binding.ivPermAccessibility.setColorFilter(
            ContextCompat.getColor(this, if (hasAccessibility) R.color.accent_green else R.color.text_muted)
        )
        binding.btnPermAccessibility.text = if (hasAccessibility) "OK" else "Enable"
    }

    private fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun startMonitorServiceIfReady() {
        if (!hasCameraPermission()) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Enable \"Display over other apps\" first", Toast.LENGTH_SHORT).show()
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }
        if (TapAccessibilityService.instance == null) {
            Toast.makeText(
                this,
                "Enable BlinkTap in Accessibility to tap outside the app (you can still test with the cube!)",
                Toast.LENGTH_LONG
            ).show()
        }

        AppState.resetBlinkCount()
        val intent = Intent(this, BlinkMonitorService::class.java)
            .setAction(BlinkMonitorService.ACTION_START)
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopMonitorService() {
        stopService(Intent(this, BlinkMonitorService::class.java))
    }
}
