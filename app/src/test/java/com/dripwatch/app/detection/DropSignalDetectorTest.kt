package com.dripwatch.app.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class DropSignalDetectorTest {

    private fun makeStaticPatch(size: Int, base: Float = 120f, noiseSeed: Int = 0): FloatArray {
        return FloatArray(size) { i ->
            base + sin((i + noiseSeed) * 0.37f) * 1.1f
        }
    }

    private fun makeDropletPatch(size: Int, base: Float = 120f, dropletContrast: Float = 45f): FloatArray {
        val arr = makeStaticPatch(size, base)
        // Simulate a small droplet occupying ~8% of the ROI area
        val dropCount = (size * 0.08f).toInt().coerceAtLeast(1)
        val start = size / 3
        for (i in start until (start + dropCount)) {
            arr[i] = (base + dropletContrast).coerceIn(0f, 255f)
        }
        return arr
    }

    @Test
    fun detectsPeriodicDropsWithoutDoubleCountingMultiFrameFall() {
        val detector = DropSignalDetector(warmupFrameCount = 10)
        val config = DetectionConfig(sensitivity = 0.6f, refractoryPeriodMs = 220L)
        val roiSize = 24 * 36
        val outerSize = 96

        var detectedDrops = 0
        val dropTimes = mutableListOf<Long>()

        // Simulate 30 FPS (33ms per frame) for ~6.5 seconds; drops fall at t = 1000, 2000, 3000, 4000, 5000 ms
        // Each drop stays visible inside ROI for 3 consecutive frames (99ms)
        val dropStarts = setOf(1000L, 2000L, 3000L, 4000L, 5000L)
        for (frame in 0 until 190) {
            val tMs = frame * 33L
            val inDropWindow = dropStarts.any { start -> tMs in start..(start + 70L) }
            val roi = if (inDropWindow) {
                makeDropletPatch(roiSize, base = 115f, dropletContrast = 42f)
            } else {
                makeStaticPatch(roiSize, base = 115f, noiseSeed = frame)
            }
            val outer = makeStaticPatch(outerSize, base = 100f, noiseSeed = frame)

            val res = detector.processFrame(roi, outer, tMs, config)
            if (frame < 10) {
                assertTrue("First 10 frames should be calibrating", res.isCalibrating)
                assertFalse("No drops during warmup", res.dropDetected)
            }
            if (res.dropDetected) {
                detectedDrops++
                dropTimes.add(tMs)
            }
        }

        assertEquals("Should detect all 5 drops exactly once each", 5, detectedDrops)
        // Verify intervals are ~1000ms
        for (i in 1 until dropTimes.size) {
            val interval = dropTimes[i] - dropTimes[i - 1]
            assertTrue("Expected ~1000ms interval, got $interval", interval in 930L..1070L)
        }
    }

    @Test
    fun rejectsGlobalCameraShake() {
        val detector = DropSignalDetector(warmupFrameCount = 8)
        val config = DetectionConfig(sensitivity = 0.65f)
        val roiSize = 24 * 36
        val outerSize = 96

        // Warmup with steady scene
        for (f in 0 until 15) {
            detector.processFrame(
                makeStaticPatch(roiSize, base = 110f, noiseSeed = f),
                makeStaticPatch(outerSize, base = 110f, noiseSeed = f),
                f * 33L,
                config
            )
        }

        // Sudden camera shake: both outer background and ROI shift strongly by +28 luminance
        val shakeRes = detector.processFrame(
            makeStaticPatch(roiSize, base = 138f, noiseSeed = 99),
            makeStaticPatch(outerSize, base = 138f, noiseSeed = 99),
            15 * 33L,
            config
        )

        assertTrue("Shake should be detected", shakeRes.isCameraShaking)
        assertFalse("Shake must not trigger a false drop", shakeRes.dropDetected)
    }

    @Test
    fun adaptsToGradualLightingDriftWithoutFalsePositives() {
        val detector = DropSignalDetector(warmupFrameCount = 10)
        val config = DetectionConfig(sensitivity = 0.55f)
        val roiSize = 24 * 36
        val outerSize = 96

        var falseDrops = 0
        for (f in 0 until 150) {
            // Smooth ambient illumination drift of +0.25 luminance per frame
            val ambient = 90f + f * 0.25f
            val res = detector.processFrame(
                makeStaticPatch(roiSize, base = ambient, noiseSeed = f),
                makeStaticPatch(outerSize, base = ambient, noiseSeed = f),
                f * 33L,
                config
            )
            if (res.dropDetected) falseDrops++
        }

        assertEquals("Gradual lighting drift should not cause false drops", 0, falseDrops)
    }
}
