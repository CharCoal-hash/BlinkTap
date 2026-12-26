package com.blinktap.app.detection

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.blinktap.app.model.BlinkConfig
import com.blinktap.app.state.AppState
import com.blinktap.app.state.EyeSnapshot
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Low-latency CameraX analyzer powered by bundled ML Kit Face Detection.
 *
 * Uses FAST mode with landmarks/contours disabled and only eye-open classification enabled
 * to maximize frame rate and minimize blink-to-tap latency for Geometry Dash.
 */
class BlinkAnalyzer(
    private val detector: BlinkDetector = BlinkDetector(),
    private val onAction: (BlinkAction) -> Unit
) : ImageAnalysis.Analyzer {

    private val isProcessing = AtomicBoolean(false)
    private var frameCount = 0
    private var fpsWindowStartMs = SystemClock.elapsedRealtime()
    private var currentFps = 0

    private val faceDetector: FaceDetector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setMinFaceSize(0.22f)
            .build()
        FaceDetection.getClient(options)
    }

    fun resetState() {
        detector.reset()
    }

    fun close() {
        runCatching { faceDetector.close() }
    }

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image
        if (mediaImage == null || !isProcessing.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }

        val startMs = SystemClock.elapsedRealtime()
        val rotation = imageProxy.imageInfo.rotationDegrees
        val inputImage = InputImage.fromMediaImage(mediaImage, rotation)

        faceDetector.process(inputImage)
            .addOnSuccessListener { faces ->
                val endMs = SystemClock.elapsedRealtime()
                val inferenceMs = (endMs - startMs).coerceAtLeast(0L)
                updateFps(endMs)

                val primaryFace = pickPrimaryFace(faces)
                val config = AppState.config.value

                if (primaryFace != null) {
                    val leftOpen = primaryFace.leftEyeOpenProbability
                    val rightOpen = primaryFace.rightEyeOpenProbability

                    val action = if (AppState.monitoringPaused.value) {
                        detector.reset()
                        BlinkAction.NONE
                    } else {
                        detector.processFrame(leftOpen, rightOpen, endMs, config)
                    }

                    AppState.updateEyeSnapshot(
                        EyeSnapshot(
                            faceDetected = true,
                            leftEyeOpen = leftOpen ?: 0f,
                            rightEyeOpen = rightOpen ?: 0f,
                            eyesClosed = detector.isClosed,
                            inferenceMs = inferenceMs,
                            fps = currentFps
                        )
                    )

                    if (action != BlinkAction.NONE) {
                        onAction(action)
                    }
                } else {
                    val action = if (AppState.monitoringPaused.value) {
                        detector.reset()
                        BlinkAction.NONE
                    } else {
                        detector.processFrame(null, null, endMs, config)
                    }

                    AppState.updateEyeSnapshot(
                        EyeSnapshot(
                            faceDetected = false,
                            leftEyeOpen = 0f,
                            rightEyeOpen = 0f,
                            eyesClosed = false,
                            inferenceMs = inferenceMs,
                            fps = currentFps
                        )
                    )

                    if (action != BlinkAction.NONE) {
                        onAction(action)
                    }
                }
            }
            .addOnFailureListener {
                // Swallow transient frame errors and keep stream alive
            }
            .addOnCompleteListener {
                isProcessing.set(false)
                imageProxy.close()
            }
    }

    /** Pick the largest face in frame (the player closest to the screen). */
    private fun pickPrimaryFace(faces: List<Face>): Face? {
        if (faces.isEmpty()) return null
        if (faces.size == 1) return faces[0]
        return faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
    }

    private fun updateFps(nowMs: Long) {
        frameCount++
        val elapsed = nowMs - fpsWindowStartMs
        if (elapsed >= 500L) {
            currentFps = ((frameCount * 1000L) / elapsed).toInt()
            frameCount = 0
            fpsWindowStartMs = nowMs
        }
    }
}
