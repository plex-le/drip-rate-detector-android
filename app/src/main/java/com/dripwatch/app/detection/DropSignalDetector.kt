package com.dripwatch.app.detection

import kotlin.math.abs
import kotlin.math.max

/**
 * Real-time IV droplet detector operating on downsampled grayscale luminance patches.
 *
 * Uses an exponential moving average (EMA) background model inside the drip chamber ROI,
 * top-K% delta energy aggregation (so small transparent droplets are not diluted by a large ROI),
 * an outer-ring global motion estimator for hand-shake rejection, and an adaptive threshold
 * with hysteresis and refractory period to prevent double-counting.
 */
class DropSignalDetector(
    private val warmupFrameCount: Int = 12
) {
    private var roiBackground: FloatArray = FloatArray(0)
    private var outerBackground: FloatArray = FloatArray(0)
    private var deltaScratch: FloatArray = FloatArray(0)

    private var framesProcessed: Int = 0
    private var noiseMean: Float = 1.5f
    private var noiseMad: Float = 0.8f

    private var inPulse: Boolean = false
    private var lastDropTimestampMs: Long = Long.MIN_VALUE / 4
    private var shakeCooldownUntilMs: Long = Long.MIN_VALUE / 4

    fun reset() {
        roiBackground = FloatArray(0)
        outerBackground = FloatArray(0)
        deltaScratch = FloatArray(0)
        framesProcessed = 0
        noiseMean = 1.5f
        noiseMad = 0.8f
        inPulse = false
        lastDropTimestampMs = Long.MIN_VALUE / 4
        shakeCooldownUntilMs = Long.MIN_VALUE / 4
    }

    /**
     * Process one video frame's sampled ROI luminance patch and surrounding reference patch.
     * Pixel values should be in [0f, 255f].
     */
    fun processFrame(
        roiPixels: FloatArray,
        outerPixels: FloatArray,
        timestampMs: Long,
        config: DetectionConfig
    ): FrameAnalysisResult {
        if (roiPixels.isEmpty()) {
            return FrameAnalysisResult(
                timestampMs = timestampMs,
                roiEnergy = 0f,
                globalEnergy = 0f,
                adaptiveThreshold = computeThreshold(config),
                dropDetected = false,
                isCameraShaking = false,
                isCalibrating = true
            )
        }

        // Re-initialize background model if ROI sample dimensions changed
        if (roiBackground.size != roiPixels.size || outerBackground.size != outerPixels.size) {
            roiBackground = roiPixels.copyOf()
            outerBackground = outerPixels.copyOf()
            deltaScratch = FloatArray(roiPixels.size)
            framesProcessed = 1
            noiseMean = 1.2f
            noiseMad = 0.7f
            inPulse = false
            return FrameAnalysisResult(
                timestampMs = timestampMs,
                roiEnergy = 0f,
                globalEnergy = 0f,
                adaptiveThreshold = computeThreshold(config),
                dropDetected = false,
                isCameraShaking = false,
                isCalibrating = true
            )
        }

        // 1. Measure global motion in outer reference pixels for camera-shake rejection
        var outerSum = 0f
        for (i in outerPixels.indices) {
            val diff = abs(outerPixels[i] - outerBackground[i])
            outerSum += diff
            outerBackground[i] += OUTER_BG_ALPHA * (outerPixels[i] - outerBackground[i])
        }
        val globalEnergy = if (outerPixels.isNotEmpty()) outerSum / outerPixels.size else 0f

        // 2. Measure per-pixel absolute difference inside ROI against EMA background
        var roiMeanSum = 0f
        for (i in roiPixels.indices) {
            val diff = abs(roiPixels[i] - roiBackground[i])
            deltaScratch[i] = diff
            roiMeanSum += diff
        }
        val meanDelta = roiMeanSum / roiPixels.size

        // Emphasize localized droplet motion using top-10% delta energy (avoids dilution in roomy ROIs)
        val topKEnergy = computeTopFractionMean(deltaScratch, TOP_PIXEL_FRACTION)
        val roiEnergy = 0.35f * meanDelta + 0.65f * topKEnergy

        framesProcessed++

        // 3. Warmup / calibration phase
        if (framesProcessed <= warmupFrameCount) {
            updateRoiBackground(roiPixels, WARMUP_BG_ALPHA)
            noiseMean = if (framesProcessed == 2) roiEnergy else (0.8f * noiseMean + 0.2f * roiEnergy)
            noiseMad = 0.8f * noiseMad + 0.2f * abs(roiEnergy - noiseMean)
            return FrameAnalysisResult(
                timestampMs = timestampMs,
                roiEnergy = roiEnergy,
                globalEnergy = globalEnergy,
                adaptiveThreshold = computeThreshold(config),
                dropDetected = false,
                isCameraShaking = false,
                isCalibrating = true
            )
        }

        val threshold = computeThreshold(config)

        // 4. Camera shake detection: large background motion outside the drip chamber
        val shakeDetected = globalEnergy > SHAKE_ENERGY_THRESHOLD &&
            roiEnergy < globalEnergy * SHAKE_DOMINANCE_RATIO
        if (shakeDetected) {
            shakeCooldownUntilMs = timestampMs + SHAKE_COOLDOWN_MS
            // Faster background adaptation after camera movement settles
            updateRoiBackground(roiPixels, SHAKE_BG_ALPHA)
            inPulse = false
            return FrameAnalysisResult(
                timestampMs = timestampMs,
                roiEnergy = roiEnergy,
                globalEnergy = globalEnergy,
                adaptiveThreshold = threshold,
                dropDetected = false,
                isCameraShaking = true,
                isCalibrating = false
            )
        }

        val inShakeCooldown = timestampMs < shakeCooldownUntilMs

        // 5. Hysteresis & refractory-period droplet peak detection
        var dropDetected = false
        if (!inPulse) {
            val refractoryElapsed = (timestampMs - lastDropTimestampMs) >= config.refractoryPeriodMs
            if (!inShakeCooldown && refractoryElapsed && roiEnergy >= threshold) {
                dropDetected = true
                inPulse = true
                lastDropTimestampMs = timestampMs
            }
        } else {
            // Release pulse lock once energy falls below hysteresis release level
            if (roiEnergy < threshold * HYSTERESIS_RELEASE_FACTOR) {
                inPulse = false
            }
        }

        // 6. Adapt background and noise floor only during quiet frames so droplets don't corrupt them
        val isQuiet = !inPulse && roiEnergy < threshold * 0.72f
        if (isQuiet) {
            updateRoiBackground(roiPixels, QUIET_BG_ALPHA)
            noiseMean += NOISE_ALPHA * (roiEnergy - noiseMean)
            val dev = abs(roiEnergy - noiseMean)
            noiseMad += NOISE_ALPHA * (dev - noiseMad)
        } else {
            // Very slow background creep so permanently changed illumination still recovers eventually
            updateRoiBackground(roiPixels, PULSE_BG_ALPHA)
        }

        return FrameAnalysisResult(
            timestampMs = timestampMs,
            roiEnergy = roiEnergy,
            globalEnergy = globalEnergy,
            adaptiveThreshold = threshold,
            dropDetected = dropDetected,
            isCameraShaking = inShakeCooldown,
            isCalibrating = false
        )
    }

    private fun computeThreshold(config: DetectionConfig): Float {
        val s = config.sensitivity.coerceIn(0f, 1f)
        // High sensitivity (1.0) -> smaller sigma multiplier & lower floor
        // Low sensitivity (0.0) -> stricter sigma multiplier & higher floor
        val sigmaK = 6.2f - s * 3.6f // 6.2 down to 2.6
        val minFloor = 13.0f - s * 8.5f // 13.0 down to 4.5
        val effectiveSpread = max(noiseMad, 0.9f)
        return max(minFloor, noiseMean + sigmaK * effectiveSpread)
    }

    private fun updateRoiBackground(roiPixels: FloatArray, alpha: Float) {
        for (i in roiPixels.indices) {
            roiBackground[i] += alpha * (roiPixels[i] - roiBackground[i])
        }
    }

    /**
     * Computes the mean of the top [fraction] largest values in [values].
     * Uses a compact top-K min-heap / partial selection or sort on small ROI patch (~400-864 elements).
     */
    internal fun computeTopFractionMean(values: FloatArray, fraction: Float): Float {
        if (values.isEmpty()) return 0f
        val k = max(1, (values.size * fraction).toInt())
        val sorted = values.copyOf()
        sorted.sort()
        var sum = 0f
        val start = sorted.size - k
        for (i in start until sorted.size) {
            sum += sorted[i]
        }
        return sum / k
    }

    companion object {
        private const val TOP_PIXEL_FRACTION = 0.10f
        private const val WARMUP_BG_ALPHA = 0.25f
        private const val QUIET_BG_ALPHA = 0.08f
        private const val PULSE_BG_ALPHA = 0.015f
        private const val SHAKE_BG_ALPHA = 0.30f
        private const val OUTER_BG_ALPHA = 0.16f
        private const val NOISE_ALPHA = 0.06f
        private const val SHAKE_ENERGY_THRESHOLD = 9.5f
        private const val SHAKE_DOMINANCE_RATIO = 2.4f
        private const val SHAKE_COOLDOWN_MS = 320L
        private const val HYSTERESIS_RELEASE_FACTOR = 0.65f
    }
}
