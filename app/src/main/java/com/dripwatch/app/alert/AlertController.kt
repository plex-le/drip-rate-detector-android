package com.dripwatch.app.alert

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.dripwatch.app.detection.DetectionConfig
import com.dripwatch.app.detection.MonitorStatus

/**
 * Manages throttled acoustic and haptic alerts for abnormal infusion states
 * (stalled/empty, too fast, too slow).
 */
class AlertController(context: Context) {

    private val appContext = context.applicationContext
    private var toneGenerator: ToneGenerator? = null
    private var lastAlertElapsedMs: Long = 0L

    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    fun onStatusUpdated(status: MonitorStatus, config: DetectionConfig) {
        val isAlertStatus = status == MonitorStatus.STALLED ||
            status == MonitorStatus.TOO_FAST ||
            status == MonitorStatus.TOO_SLOW
        if (!isAlertStatus) return

        val now = SystemClock.elapsedRealtime()
        val cooldownMs = if (status == MonitorStatus.STALLED) 3000L else 4500L
        if (now - lastAlertElapsedMs < cooldownMs) return
        lastAlertElapsedMs = now

        if (config.enableSoundAlert) {
            playTone(isUrgent = status == MonitorStatus.STALLED)
        }
        if (config.enableVibration) {
            vibrate(isUrgent = status == MonitorStatus.STALLED)
        }
    }

    fun onShakeAutoLocked(config: DetectionConfig) {
        if (!config.enableVibration) return
        runCatching {
            val v = vibrator ?: return
            if (!v.hasVibrator()) return
            v.vibrate(VibrationEffect.createOneShot(65, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun playTone(isUrgent: Boolean) {
        runCatching {
            if (toneGenerator == null) {
                toneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 80)
            }
            val tone = if (isUrgent) {
                ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK
            } else {
                ToneGenerator.TONE_PROP_BEEP2
            }
            val durationMs = if (isUrgent) 450 else 220
            toneGenerator?.startTone(tone, durationMs)
        }
    }

    private fun vibrate(isUrgent: Boolean) {
        runCatching {
            val v = vibrator ?: return
            if (!v.hasVibrator()) return
            if (isUrgent) {
                val pattern = longArrayOf(0, 220, 120, 220)
                v.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                v.vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
    }

    fun release() {
        runCatching { toneGenerator?.release() }
        toneGenerator = null
    }
}
