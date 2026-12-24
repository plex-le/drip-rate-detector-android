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
        for (i in 1 until dropTimes.size) {
            val interval = dropTimes[i] - dropTimes[i - 1]
            assertTrue("Expected ~1000ms interval, got $interval", interval in 930L..1070L)
        }
    }

    @Test
    fun rejectsGlobalCameraShakeAndAutoLocksThenAutoUnlocksWhenSteady() {
        val detector = DropSignalDetector(warmupFrameCount = 8)
        val config = DetectionConfig(
            sensitivity = 0.65f,
            enableShakeAutoLock = true,
            shakeLockAutoUnlock = true,
            shakeSettleSeconds = 1.0f,
            shakeSensitivity = 0.55f
        )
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

        // Strong camera bump (+28 luminance across both outer and ROI) -> triggers shake auto-lock
        val shakeRes = detector.processFrame(
            makeStaticPatch(roiSize, base = 138f, noiseSeed = 99),
            makeStaticPatch(outerSize, base = 138f, noiseSeed = 99),
            15 * 33L,
            config
        )

        assertTrue("Shake should be detected", shakeRes.isCameraShaking)
        assertTrue("Strong shake should engage shake auto-lock", shakeRes.isShakeLocked)
        assertFalse("Shake must not trigger a false drop", shakeRes.dropDetected)

        // Hold steady at new luminance (138f) for ~1.8s so background settles and 1.0s auto-unlock completes
        var unlockedAtFrame = -1
        var sawPartialProgress = false
        for (f in 16 until 80) {
            val tMs = f * 33L
            val res = detector.processFrame(
                makeStaticPatch(roiSize, base = 138f, noiseSeed = f),
                makeStaticPatch(outerSize, base = 138f, noiseSeed = f),
                tMs,
                config
            )
            assertFalse("Must not emit false drops while recovering from shake lock", res.dropDetected)
            if (res.isShakeLocked && res.shakeSettleProgress in 0.1f..0.9f) {
                sawPartialProgress = true
            }
            if (!res.isShakeLocked && unlockedAtFrame == -1) {
                unlockedAtFrame = f
            }
        }

        assertTrue("Should report smooth stability progress while locked", sawPartialProgress)
        assertTrue("Should auto-unlock once steady for shakeSettleSeconds", unlockedAtFrame in 20..79)

        // After brief post-unlock recalibration, real droplets are detected cleanly again
        var dropAfterUnlock = false
        for (f in 80 until 100) {
            val roi = if (f == 90) {
                makeDropletPatch(roiSize, base = 138f, dropletContrast = 45f)
            } else {
                makeStaticPatch(roiSize, base = 138f, noiseSeed = f)
            }
            val res = detector.processFrame(
                roi,
                makeStaticPatch(outerSize, base = 138f, noiseSeed = f),
                f * 33L,
                config
            )
            if (res.dropDetected) dropAfterUnlock = true
        }
        assertTrue("Should detect drops normally after auto-unlock", dropAfterUnlock)
    }

    @Test
    fun manualUnlockOnlyModeStaysLockedUntilExplicitUnlock() {
        val detector = DropSignalDetector(warmupFrameCount = 8)
        val config = DetectionConfig(
            enableShakeAutoLock = true,
            shakeLockAutoUnlock = false,
            shakeSensitivity = 0.6f
        )
        val roiSize = 24 * 36
        val outerSize = 96

        for (f in 0 until 12) {
            detector.processFrame(
                makeStaticPatch(roiSize, base = 100f, noiseSeed = f),
                makeStaticPatch(outerSize, base = 100f, noiseSeed = f),
                f * 33L,
                config
            )
        }

        // Trigger lock via strong shake
        val locked = detector.processFrame(
            makeStaticPatch(roiSize, base = 132f, noiseSeed = 50),
            makeStaticPatch(outerSize, base = 132f, noiseSeed = 50),
            12 * 33L,
            config
        )
        assertTrue(locked.isShakeLocked)

        // Even after 3 seconds steady, remains locked because shakeLockAutoUnlock = false
        var lastRes = locked
        for (f in 13 until 110) {
            lastRes = detector.processFrame(
                makeStaticPatch(roiSize, base = 132f, noiseSeed = f),
                makeStaticPatch(outerSize, base = 132f, noiseSeed = f),
                f * 33L,
                config
            )
        }
        assertTrue("Should stay locked when auto-unlock is disabled", lastRes.isShakeLocked)

        // Manual unlock releases lock cleanly and recalibrates
        detector.unlockShakeLock()
        val afterUnlock = detector.processFrame(
            makeStaticPatch(roiSize, base = 132f, noiseSeed = 111),
            makeStaticPatch(outerSize, base = 132f, noiseSeed = 111),
            111 * 33L,
            config
        )
        assertFalse("Manual unlock must clear shake lock", afterUnlock.isShakeLocked)
        assertTrue("Manual unlock should trigger short recalibration", afterUnlock.isCalibrating)
    }

    @Test
    fun adaptsToGradualLightingDriftWithoutFalsePositives() {
        val detector = DropSignalDetector(warmupFrameCount = 10)
        val config = DetectionConfig(sensitivity = 0.55f)
        val roiSize = 24 * 36
        val outerSize = 96

        var falseDrops = 0
        for (f in 0 until 150) {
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
