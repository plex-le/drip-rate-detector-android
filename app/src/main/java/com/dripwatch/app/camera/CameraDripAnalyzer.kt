package com.dripwatch.app.camera

import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.dripwatch.app.detection.DetectionConfig
import com.dripwatch.app.detection.DropSignalDetector
import com.dripwatch.app.detection.FrameAnalysisResult
import com.dripwatch.app.detection.NormalizedRect
import com.dripwatch.app.detection.RoiCoordinateMapper
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * CameraX ImageAnalysis.Analyzer that extracts downsampled luminance patches directly
 * from the Y plane (YUV_420_888) with zero per-frame allocations and feeds [DropSignalDetector].
 */
class CameraDripAnalyzer(
    private val detector: DropSignalDetector = DropSignalDetector(),
    private val onFrameAnalyzed: (FrameAnalysisResult, Int) -> Unit
) : ImageAnalysis.Analyzer {

    private val roiRef = AtomicReference(NormalizedRect.DEFAULT_DRIP_CHAMBER)
    private val configRef = AtomicReference(DetectionConfig())
    private val previewSizeRef = AtomicReference(0 to 0)
    private val pausedRef = AtomicBoolean(false)
    private val pendingResetRef = AtomicBoolean(false)
    private val pendingUnlockRef = AtomicBoolean(false)

    // Pre-allocated sampling buffers to avoid GC pressure at 30-60 FPS
    private val roiBuffer = FloatArray(ROI_COLS * ROI_ROWS)
    private val outerBuffer = FloatArray(OUTER_SAMPLE_COUNT)

    // Lightweight FPS tracker
    private var fpsFrameCount = 0
    private var fpsWindowStartMs = 0L
    private var currentFps = 0

    fun updateRoi(rect: NormalizedRect) {
        val prev = roiRef.getAndSet(rect)
        if (prev != rect) {
            pendingResetRef.set(true)
        }
    }

    fun updateConfig(config: DetectionConfig) {
        configRef.set(config)
    }

    fun updatePreviewSize(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            previewSizeRef.set(width to height)
        }
    }

    fun setPaused(paused: Boolean) {
        pausedRef.set(paused)
    }

    fun requestDetectorReset() {
        pendingResetRef.set(true)
    }

    fun requestUnlockShakeLock() {
        pendingUnlockRef.set(true)
    }

    override fun analyze(image: ImageProxy) {
        try {
            if (pausedRef.get()) return

            if (pendingResetRef.getAndSet(false)) {
                detector.reset()
                pendingUnlockRef.set(false)
            } else if (pendingUnlockRef.getAndSet(false)) {
                detector.unlockShakeLock()
            }

            val nowMs = SystemClock.elapsedRealtime()
            updateFps(nowMs)

            val yPlane = image.planes.firstOrNull() ?: return
            val buffer = yPlane.buffer
            val rowStride = yPlane.rowStride
            val pixelStride = yPlane.pixelStride
            val imgW = image.width
            val imgH = image.height
            val rotation = image.imageInfo.rotationDegrees

            val (previewW, previewH) = previewSizeRef.get()
            val roi = roiRef.get()

            // 1. Sample 24x36 grid inside the normalized ROI
            var idx = 0
            for (r in 0 until ROI_ROWS) {
                val py = roi.top + (r + 0.5f) / ROI_ROWS * roi.height
                for (c in 0 until ROI_COLS) {
                    val px = roi.left + (c + 0.5f) / ROI_COLS * roi.width
                    val pt = RoiCoordinateMapper.previewNormToBufferPixel(
                        px = px,
                        py = py,
                        previewWidth = previewW,
                        previewHeight = previewH,
                        bufferWidth = imgW,
                        bufferHeight = imgH,
                        rotationDegrees = rotation
                    )
                    val offset = pt.y * rowStride + pt.x * pixelStride
                    roiBuffer[idx++] = if (offset in 0 until buffer.limit()) {
                        (buffer.get(offset).toInt() and 0xFF).toFloat()
                    } else {
                        0f
                    }
                }
            }

            // 2. Sample outer reference ring outside ROI to distinguish camera shake from droplets
            var outerIdx = 0
            for (r in 0 until OUTER_GRID) {
                val py = 0.08f + (r + 0.5f) / OUTER_GRID * 0.84f
                for (c in 0 until OUTER_GRID) {
                    val px = 0.08f + (c + 0.5f) / OUTER_GRID * 0.84f
                    val insideExpandedRoi = px in (roi.left - 0.04f)..(roi.right + 0.04f) &&
                        py in (roi.top - 0.04f)..(roi.bottom + 0.04f)
                    if (!insideExpandedRoi && outerIdx < OUTER_SAMPLE_COUNT) {
                        val pt = RoiCoordinateMapper.previewNormToBufferPixel(
                            px = px,
                            py = py,
                            previewWidth = previewW,
                            previewHeight = previewH,
                            bufferWidth = imgW,
                            bufferHeight = imgH,
                            rotationDegrees = rotation
                        )
                        val offset = pt.y * rowStride + pt.x * pixelStride
                        outerBuffer[outerIdx++] = if (offset in 0 until buffer.limit()) {
                            (buffer.get(offset).toInt() and 0xFF).toFloat()
                        } else {
                            0f
                        }
                    }
                }
            }

            // Fill any remaining outer slots stably if ROI was very large
            while (outerIdx < OUTER_SAMPLE_COUNT) {
                outerBuffer[outerIdx] = if (outerIdx > 0) outerBuffer[outerIdx - 1] else 0f
                outerIdx++
            }

            val result = detector.processFrame(
                roiPixels = roiBuffer,
                outerPixels = outerBuffer,
                timestampMs = nowMs,
                config = configRef.get()
            )
            onFrameAnalyzed(result, currentFps)
        } finally {
            image.close()
        }
    }

    private fun updateFps(nowMs: Long) {
        if (fpsWindowStartMs == 0L) {
            fpsWindowStartMs = nowMs
        }
        fpsFrameCount++
        val elapsed = nowMs - fpsWindowStartMs
        if (elapsed >= 1000L) {
            currentFps = ((fpsFrameCount * 1000L) / elapsed).toInt()
            fpsFrameCount = 0
            fpsWindowStartMs = nowMs
        }
    }

    companion object {
        private const val ROI_COLS = 24
        private const val ROI_ROWS = 36
        private const val OUTER_GRID = 12
        private const val OUTER_SAMPLE_COUNT = 96
    }
}
