package com.dripwatch.app.detection

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Converts discrete droplet timestamps into clinically meaningful infusion metrics:
 * drops/min (gtt/min), mL/h, infused volume, estimated remaining time, interval stability,
 * and alert status (normal / too fast / too slow / stalled / shake-locked).
 */
class DripRateCalculator(
    private val maxStoredTimestamps: Int = 20,
    private val windowIntervals: Int = 8
) {
    private val dropTimestamps = ArrayDeque<Long>()
    private var totalDrops: Int = 0
    private var sessionStartMs: Long? = null
    private var stallGraceStartMs: Long? = null

    fun reset() {
        dropTimestamps.clear()
        totalDrops = 0
        sessionStartMs = null
        stallGraceStartMs = null
    }

    /**
     * Grants a fresh stall-detection grace window after resuming from pause or shake auto-lock
     * so repositioning the camera does not immediately trigger a false stall alarm.
     */
    fun notifyResumed(nowMs: Long) {
        stallGraceStartMs = nowMs
    }

    fun recordDrop(timestampMs: Long) {
        if (sessionStartMs == null) {
            sessionStartMs = timestampMs
        }
        val prev = dropTimestamps.lastOrNull()
        if (prev != null && timestampMs <= prev) return

        dropTimestamps.addLast(timestampMs)
        while (dropTimestamps.size > maxStoredTimestamps) {
            dropTimestamps.removeFirst()
        }
        totalDrops++
        stallGraceStartMs = null
    }

    fun computeMetrics(
        nowMs: Long,
        config: DetectionConfig,
        isPaused: Boolean = false,
        isCalibrating: Boolean = false,
        isCameraShaking: Boolean = false,
        isShakeLocked: Boolean = false
    ): DripMetrics {
        val lastDropMs = dropTimestamps.lastOrNull()
        val secondsSinceLastDrop = lastDropMs?.let { max(0f, (nowMs - it) / 1000f) }
        val effectiveStallAnchorMs = if (lastDropMs != null && stallGraceStartMs != null) {
            max(lastDropMs, stallGraceStartMs!!)
        } else {
            lastDropMs
        }
        val secondsForStallCheck = effectiveStallAnchorMs?.let { max(0f, (nowMs - it) / 1000f) }

        val dropFactor = config.dropFactor.coerceAtLeast(1)
        val infusedVolumeMl = totalDrops.toFloat() / dropFactor

        // Build recent valid inter-drop intervals
        val maxValidIntervalMs = max(config.stallTimeoutSec * 1000L, 25_000L)
        val intervals = mutableListOf<Long>()
        if (dropTimestamps.size >= 2) {
            val list = dropTimestamps.toList()
            for (i in 1 until list.size) {
                val delta = list[i] - list[i - 1]
                if (delta in 120L..maxValidIntervalMs) {
                    intervals.add(delta)
                }
            }
        }
        val recentIntervals = if (intervals.size > windowIntervals) {
            intervals.takeLast(windowIntervals)
        } else {
            intervals
        }

        val lastIntervalMs = recentIntervals.lastOrNull()
        val robustIntervalMs = computeRobustIntervalMs(recentIntervals)
        val dropsPerMinute = if (robustIntervalMs != null && robustIntervalMs > 0f) {
            (60_000f / robustIntervalMs).coerceIn(0f, 360f)
        } else {
            0f
        }
        val mlPerHour = dropsPerMinute * 60f / dropFactor

        val estimatedRemainingMinutes = if (config.remainingVolumeMl > 0f && mlPerHour > 0.5f) {
            val remainingMl = max(0f, config.remainingVolumeMl - infusedVolumeMl)
            (remainingMl / mlPerHour) * 60f
        } else {
            null
        }

        val stabilityScore = computeStabilityScore(recentIntervals, robustIntervalMs)

        val status = resolveStatus(
            isPaused = isPaused,
            isShakeLocked = isShakeLocked,
            isCalibrating = isCalibrating,
            isCameraShaking = isCameraShaking,
            secondsForStallCheck = secondsForStallCheck,
            dropsPerMinute = dropsPerMinute,
            hasRate = robustIntervalMs != null,
            config = config
        )

        return DripMetrics(
            dropsPerMinute = dropsPerMinute,
            mlPerHour = mlPerHour,
            totalDrops = totalDrops,
            infusedVolumeMl = infusedVolumeMl,
            estimatedRemainingMinutes = estimatedRemainingMinutes,
            lastIntervalMs = lastIntervalMs,
            stabilityScore = stabilityScore,
            status = status,
            secondsSinceLastDrop = secondsSinceLastDrop
        )
    }

    internal fun computeRobustIntervalMs(intervals: List<Long>): Float? {
        if (intervals.isEmpty()) return null
        if (intervals.size == 1) return intervals[0].toFloat()

        val sorted = intervals.sorted()
        val median = if (sorted.size % 2 == 1) {
            sorted[sorted.size / 2].toFloat()
        } else {
            (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) * 0.5f
        }

        if (intervals.size <= 3) {
            return median
        }

        val inliers = intervals.filter { it >= median * 0.55f && it <= median * 1.55f }
        if (inliers.isEmpty()) return median

        var weightedSum = 0f
        var weightTotal = 0f
        inliers.forEachIndexed { idx, value ->
            val w = (idx + 1).toFloat()
            weightedSum += value * w
            weightTotal += w
        }
        return weightedSum / weightTotal
    }

    private fun computeStabilityScore(intervals: List<Long>, centerMs: Float?): Float {
        if (intervals.size < 3 || centerMs == null || centerMs <= 0f) return 0f
        val avgRelativeDev = intervals
            .map { abs(it - centerMs) / centerMs }
            .average()
            .toFloat()
        return (1f - avgRelativeDev / 0.40f).coerceIn(0f, 1f)
    }

    private fun resolveStatus(
        isPaused: Boolean,
        isShakeLocked: Boolean,
        isCalibrating: Boolean,
        isCameraShaking: Boolean,
        secondsForStallCheck: Float?,
        dropsPerMinute: Float,
        hasRate: Boolean,
        config: DetectionConfig
    ): MonitorStatus {
        if (isPaused) return MonitorStatus.PAUSED
        if (isShakeLocked) return MonitorStatus.SHAKE_LOCKED
        if (isCalibrating) return MonitorStatus.CALIBRATING
        if (isCameraShaking) return MonitorStatus.UNSTABLE_CAMERA

        if (secondsForStallCheck != null && secondsForStallCheck >= config.stallTimeoutSec) {
            return MonitorStatus.STALLED
        }
        if (!hasRate) {
            return MonitorStatus.WAITING
        }

        val roundedRate = dropsPerMinute.roundToInt()
        return when {
            roundedRate > config.targetMaxRate -> MonitorStatus.TOO_FAST
            roundedRate < config.targetMinRate -> MonitorStatus.TOO_SLOW
            else -> MonitorStatus.NORMAL
        }
    }
}
