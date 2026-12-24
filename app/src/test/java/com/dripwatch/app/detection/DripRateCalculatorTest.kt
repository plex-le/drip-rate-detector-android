package com.dripwatch.app.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DripRateCalculatorTest {

    @Test
    fun calculatesAccurateRateFlowAndEta() {
        val calc = DripRateCalculator()
        val config = DetectionConfig(
            dropFactor = 20,
            targetMinRate = 40,
            targetMaxRate = 70,
            remainingVolumeMl = 250f,
            stallTimeoutSec = 10
        )

        // 60 drops/min = 1 drop every 1000ms
        for (i in 0 until 8) {
            calc.recordDrop(1_000L + i * 1_000L)
        }

        val metrics = calc.computeMetrics(nowMs = 8_500L, config = config)
        assertEquals(60f, metrics.dropsPerMinute, 0.5f)
        // 60 drops/min * 60 / 20 drops/mL = 180 mL/h
        assertEquals(180f, metrics.mlPerHour, 1.0f)
        assertEquals(8, metrics.totalDrops)
        assertEquals(0.4f, metrics.infusedVolumeMl, 0.01f)
        assertEquals(MonitorStatus.NORMAL, metrics.status)
        assertTrue("Stability should be high for uniform intervals", metrics.stabilityScore > 0.9f)
        assertNotNull(metrics.estimatedRemainingMinutes)
        // ~249.6 mL / 180 mL/h * 60 min = ~83.2 min
        assertEquals(83.2f, metrics.estimatedRemainingMinutes!!, 1.0f)
    }

    @Test
    fun singleMissedDropOutlierDoesNotCorruptRate() {
        val calc = DripRateCalculator()
        val config = DetectionConfig(dropFactor = 20, targetMinRate = 50, targetMaxRate = 70)

        // Regular 1000ms cadence with one missed drop (2000ms gap between 3000 and 5000)
        val timestamps = listOf(1000L, 2000L, 3000L, 5000L, 6000L, 7000L, 8000L)
        timestamps.forEach { calc.recordDrop(it) }

        val metrics = calc.computeMetrics(nowMs = 8500L, config = config)
        assertEquals(60f, metrics.dropsPerMinute, 2.0f)
        assertEquals(MonitorStatus.NORMAL, metrics.status)
    }

    @Test
    fun detectsTooFastTooSlowAndStalledStatuses() {
        val config = DetectionConfig(
            targetMinRate = 30,
            targetMaxRate = 60,
            stallTimeoutSec = 10
        )

        // Too fast: 100 drops/min (600ms intervals)
        val fastCalc = DripRateCalculator()
        listOf(1000L, 1600L, 2200L, 2800L).forEach { fastCalc.recordDrop(it) }
        assertEquals(MonitorStatus.TOO_FAST, fastCalc.computeMetrics(3000L, config).status)

        // Too slow: 20 drops/min (3000ms intervals)
        val slowCalc = DripRateCalculator()
        listOf(1000L, 4000L, 7000L, 10000L).forEach { slowCalc.recordDrop(it) }
        assertEquals(MonitorStatus.TOO_SLOW, slowCalc.computeMetrics(11000L, config).status)

        // Stalled: 12 seconds after last drop (> 10s stall timeout)
        assertEquals(MonitorStatus.STALLED, slowCalc.computeMetrics(22_500L, config).status)
    }

    @Test
    fun shakeLockPreservesRateAndGrantsPostUnlockGraceWindow() {
        val calc = DripRateCalculator()
        val config = DetectionConfig(
            dropFactor = 20,
            targetMinRate = 40,
            targetMaxRate = 70,
            stallTimeoutSec = 10
        )

        // Establish steady 60 drops/min
        listOf(1_000L, 2_000L, 3_000L, 4_000L).forEach { calc.recordDrop(it) }

        // 15 seconds later, while shake-locked -> must report SHAKE_LOCKED (NOT STALLED) and keep rate
        val lockedMetrics = calc.computeMetrics(
            nowMs = 19_000L,
            config = config,
            isShakeLocked = true
        )
        assertEquals(MonitorStatus.SHAKE_LOCKED, lockedMetrics.status)
        assertEquals(60f, lockedMetrics.dropsPerMinute, 1.0f)

        // Right after unlocking at 19_000ms -> notifyResumed grants fresh 10s grace window
        calc.notifyResumed(19_000L)
        val justUnlocked = calc.computeMetrics(nowMs = 22_000L, config = config)
        assertEquals(MonitorStatus.NORMAL, justUnlocked.status)

        // If still no drops 11s after resuming -> now correctly alerts STALLED
        val stalledLater = calc.computeMetrics(nowMs = 30_500L, config = config)
        assertEquals(MonitorStatus.STALLED, stalledLater.status)
    }
}
