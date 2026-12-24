package com.dripwatch.app.detection

/**
 * Normalized rectangle in upright portrait preview coordinates [0f, 1f].
 */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0.05f)
    val height: Float get() = (bottom - top).coerceAtLeast(0.05f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun clamped(minSize: Float = 0.08f): NormalizedRect {
        val w = (right - left).coerceIn(minSize, 0.9f)
        val h = (bottom - top).coerceIn(minSize, 0.85f)
        val l = left.coerceIn(0.03f, 0.97f - w)
        val t = top.coerceIn(0.05f, 0.95f - h)
        return NormalizedRect(l, t, l + w, t + h)
    }

    companion object {
        val DEFAULT_DRIP_CHAMBER = NormalizedRect(
            left = 0.36f,
            top = 0.28f,
            right = 0.64f,
            bottom = 0.52f
        )
    }
}

data class DetectionConfig(
    /** 0.0 = low sensitivity (fewer false positives), 1.0 = high sensitivity (small/faint drops). */
    val sensitivity: Float = 0.58f,
    /** Minimum time between two consecutive drops to avoid double-counting a single falling droplet. */
    val refractoryPeriodMs: Long = 220L,
    /** IV set drop factor in drops per mL (10, 15, 20, or 60). */
    val dropFactor: Int = 20,
    /** Lower bound of clinically desired drip rate (drops/min). */
    val targetMinRate: Int = 30,
    /** Upper bound of clinically desired drip rate (drops/min). */
    val targetMaxRate: Int = 60,
    /** Remaining infusion fluid volume in mL (0 disables remaining-time estimate). */
    val remainingVolumeMl: Float = 250f,
    /** Alert if no drop is detected for this many seconds after monitoring is active. */
    val stallTimeoutSec: Int = 12,
    /** Audible beep on alert conditions. */
    val enableSoundAlert: Boolean = true,
    /** Haptic/vibration feedback on alert conditions. */
    val enableVibration: Boolean = true,
    /** Automatically lock detection & ROI when camera shake is detected. */
    val enableShakeAutoLock: Boolean = true,
    /** Automatically unlock and recalibrate once the camera stays steady for [shakeSettleSeconds]. */
    val shakeLockAutoUnlock: Boolean = true,
    /** Continuous steady duration (seconds) required before auto-unlocking from shake lock. */
    val shakeSettleSeconds: Float = 2.0f,
    /** Shake trigger sensitivity: 0.1 = only strong bumps lock, 0.95 = slight hand tremor locks. */
    val shakeSensitivity: Float = 0.55f
)

enum class MonitorStatus {
    CALIBRATING,
    WAITING,
    NORMAL,
    TOO_FAST,
    TOO_SLOW,
    STALLED,
    UNSTABLE_CAMERA,
    SHAKE_LOCKED,
    PAUSED
}

data class FrameAnalysisResult(
    val timestampMs: Long,
    val roiEnergy: Float,
    val globalEnergy: Float,
    val adaptiveThreshold: Float,
    val dropDetected: Boolean,
    val isCameraShaking: Boolean,
    val isCalibrating: Boolean,
    val isShakeLocked: Boolean = false,
    val shakeSettleProgress: Float = 0f
)

data class WaveformSample(
    val energy: Float,
    val threshold: Float,
    val isDrop: Boolean,
    val isShaking: Boolean
)

data class DripMetrics(
    val dropsPerMinute: Float = 0f,
    val mlPerHour: Float = 0f,
    val totalDrops: Int = 0,
    val infusedVolumeMl: Float = 0f,
    val estimatedRemainingMinutes: Float? = null,
    val lastIntervalMs: Long? = null,
    val stabilityScore: Float = 0f,
    val status: MonitorStatus = MonitorStatus.CALIBRATING,
    val secondsSinceLastDrop: Float? = null
)
