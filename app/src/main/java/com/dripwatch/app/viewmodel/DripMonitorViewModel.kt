package com.dripwatch.app.viewmodel

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dripwatch.app.alert.AlertController
import com.dripwatch.app.detection.DetectionConfig
import com.dripwatch.app.detection.DripMetrics
import com.dripwatch.app.detection.DripRateCalculator
import com.dripwatch.app.detection.FrameAnalysisResult
import com.dripwatch.app.detection.MonitorStatus
import com.dripwatch.app.detection.NormalizedRect
import com.dripwatch.app.detection.WaveformSample
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.sin
import kotlin.random.Random

data class DripMonitorUiState(
    val metrics: DripMetrics = DripMetrics(),
    val config: DetectionConfig = DetectionConfig(),
    val roi: NormalizedRect = NormalizedRect.DEFAULT_DRIP_CHAMBER,
    val waveform: List<WaveformSample> = emptyList(),
    val isPaused: Boolean = false,
    val isTorchEnabled: Boolean = false,
    val linearZoom: Float = 0f,
    val fps: Int = 0,
    val dropFlashCounter: Int = 0,
    val isShakeLocked: Boolean = false,
    val shakeSettleProgress: Float = 0f,
    val unlockTrigger: Int = 0,
    val isSimulationMode: Boolean = false,
    val simulatedTargetRate: Int = 45,
    val isSettingsOpen: Boolean = false
)

class DripMonitorViewModel(application: Application) : AndroidViewModel(application) {

    private val rateCalculator = DripRateCalculator()
    private val alertController = AlertController(application)

    private val _uiState = MutableStateFlow(DripMonitorUiState())
    val uiState: StateFlow<DripMonitorUiState> = _uiState.asStateFlow()

    private val waveformBuffer = ArrayDeque<WaveformSample>(MAX_WAVEFORM_SAMPLES)

    @Volatile
    private var lastFrameCalibrating: Boolean = true

    @Volatile
    private var lastFrameShaking: Boolean = false

    @Volatile
    private var lastFrameShakeLocked: Boolean = false

    // Simulation mode shake lock state
    @Volatile
    private var simShakeLocked: Boolean = false

    @Volatile
    private var simStableSinceMs: Long? = null

    @Volatile
    private var simShakeBurstFrames: Int = 0

    private var simulationJob: Job? = null

    init {
        // Periodic refresh to update elapsed seconds and detect stalled/empty infusion
        viewModelScope.launch {
            while (true) {
                delay(500L)
                val state = _uiState.value
                if (!state.isPaused) {
                    val now = SystemClock.elapsedRealtime()
                    val locked = if (state.isSimulationMode) simShakeLocked else lastFrameShakeLocked
                    val updated = rateCalculator.computeMetrics(
                        nowMs = now,
                        config = state.config,
                        isPaused = false,
                        isCalibrating = if (state.isSimulationMode) false else lastFrameCalibrating,
                        isCameraShaking = if (state.isSimulationMode) simShakeBurstFrames > 0 else lastFrameShaking,
                        isShakeLocked = locked
                    )
                    _uiState.update { it.copy(metrics = updated, isShakeLocked = locked) }
                    alertController.onStatusUpdated(updated.status, state.config)
                }
            }
        }
    }

    /**
     * Called from CameraX analyzer background thread on every processed frame.
     */
    fun onCameraFrameAnalyzed(result: FrameAnalysisResult, fps: Int) {
        val current = _uiState.value
        if (current.isPaused || current.isSimulationMode) return

        val wasLocked = lastFrameShakeLocked
        lastFrameCalibrating = result.isCalibrating
        lastFrameShaking = result.isCameraShaking
        lastFrameShakeLocked = result.isShakeLocked

        if (!wasLocked && result.isShakeLocked) {
            alertController.onShakeAutoLocked(current.config)
        } else if (wasLocked && !result.isShakeLocked) {
            // Grant a fresh stall grace window right after unlocking
            rateCalculator.notifyResumed(result.timestampMs)
        }

        var dropIncrement = 0
        if (result.dropDetected) {
            rateCalculator.recordDrop(result.timestampMs)
            dropIncrement = 1
        }

        val sample = WaveformSample(
            energy = result.roiEnergy,
            threshold = result.adaptiveThreshold,
            isDrop = result.dropDetected,
            isShaking = result.isCameraShaking || result.isShakeLocked
        )
        val snapshot = synchronized(waveformBuffer) {
            if (waveformBuffer.size >= MAX_WAVEFORM_SAMPLES) {
                waveformBuffer.removeFirst()
            }
            waveformBuffer.addLast(sample)
            waveformBuffer.toList()
        }

        val metrics = rateCalculator.computeMetrics(
            nowMs = result.timestampMs,
            config = current.config,
            isPaused = false,
            isCalibrating = result.isCalibrating,
            isCameraShaking = result.isCameraShaking,
            isShakeLocked = result.isShakeLocked
        )

        _uiState.update { state ->
            state.copy(
                metrics = metrics,
                waveform = snapshot,
                fps = fps,
                dropFlashCounter = state.dropFlashCounter + dropIncrement,
                isShakeLocked = result.isShakeLocked,
                shakeSettleProgress = result.shakeSettleProgress
            )
        }
        alertController.onStatusUpdated(metrics.status, current.config)
    }

    /**
     * Manually unlocks an active shake auto-lock and resumes monitoring with fresh stall grace.
     */
    fun unlockShakeLock() {
        val now = SystemClock.elapsedRealtime()
        lastFrameShakeLocked = false
        simShakeLocked = false
        simStableSinceMs = null
        simShakeBurstFrames = 0
        rateCalculator.notifyResumed(now)

        _uiState.update { state ->
            val metrics = rateCalculator.computeMetrics(
                nowMs = now,
                config = state.config,
                isPaused = state.isPaused,
                isCalibrating = !state.isSimulationMode,
                isCameraShaking = false,
                isShakeLocked = false
            )
            state.copy(
                metrics = metrics,
                isShakeLocked = false,
                shakeSettleProgress = 0f,
                unlockTrigger = state.unlockTrigger + 1
            )
        }
    }

    /**
     * Toggles the shake auto-lock feature on/off directly from the HUD or settings.
     */
    fun toggleShakeAutoLock() {
        val nextEnabled = !_uiState.value.config.enableShakeAutoLock
        if (!nextEnabled && _uiState.value.isShakeLocked) {
            unlockShakeLock()
        }
        updateConfig { it.copy(enableShakeAutoLock = nextEnabled) }
    }

    /**
     * Triggers a simulated shake bump in Simulation Mode so users can test shake auto-lock directly.
     */
    fun triggerSimulatedShake() {
        val state = _uiState.value
        if (!state.isSimulationMode || state.isPaused) return
        simShakeBurstFrames = 14
        if (state.config.enableShakeAutoLock) {
            if (!simShakeLocked) {
                alertController.onShakeAutoLocked(state.config)
            }
            simShakeLocked = true
            simStableSinceMs = null
            _uiState.update { it.copy(isShakeLocked = true, shakeSettleProgress = 0f) }
        }
    }

    /**
     * Allows manual tap-to-count verification/calibration alongside or independent of camera detection.
     */
    fun recordManualDrop() {
        val state = _uiState.value
        if (state.isPaused) return
        if (state.isShakeLocked) {
            unlockShakeLock()
        }
        val now = SystemClock.elapsedRealtime()
        rateCalculator.recordDrop(now)
        lastFrameCalibrating = false
        val metrics = rateCalculator.computeMetrics(
            nowMs = now,
            config = state.config,
            isPaused = false,
            isCalibrating = false,
            isCameraShaking = false,
            isShakeLocked = false
        )
        _uiState.update {
            it.copy(
                metrics = metrics,
                dropFlashCounter = it.dropFlashCounter + 1
            )
        }
    }

    fun updateRoi(newRoi: NormalizedRect) {
        if (_uiState.value.isShakeLocked) return
        _uiState.update { it.copy(roi = newRoi.clamped()) }
    }

    fun resetRoiToDefault() {
        if (_uiState.value.isShakeLocked) {
            unlockShakeLock()
        }
        _uiState.update { it.copy(roi = NormalizedRect.DEFAULT_DRIP_CHAMBER) }
    }

    fun togglePause() {
        _uiState.update { state ->
            val nextPaused = !state.isPaused
            val now = SystemClock.elapsedRealtime()
            if (!nextPaused) {
                rateCalculator.notifyResumed(now)
            }
            val metrics = rateCalculator.computeMetrics(
                nowMs = now,
                config = state.config,
                isPaused = nextPaused,
                isCalibrating = lastFrameCalibrating,
                isCameraShaking = false,
                isShakeLocked = if (nextPaused) false else state.isShakeLocked
            )
            state.copy(isPaused = nextPaused, metrics = metrics)
        }
    }

    fun resetSession() {
        rateCalculator.reset()
        synchronized(waveformBuffer) { waveformBuffer.clear() }
        lastFrameCalibrating = !_uiState.value.isSimulationMode
        lastFrameShaking = false
        lastFrameShakeLocked = false
        simShakeLocked = false
        simStableSinceMs = null
        simShakeBurstFrames = 0
        _uiState.update { state ->
            state.copy(
                metrics = DripMetrics(
                    status = if (state.isPaused) MonitorStatus.PAUSED
                    else if (state.isSimulationMode) MonitorStatus.WAITING
                    else MonitorStatus.CALIBRATING
                ),
                waveform = emptyList(),
                dropFlashCounter = 0,
                isShakeLocked = false,
                shakeSettleProgress = 0f
            )
        }
    }

    fun toggleTorch() {
        _uiState.update { it.copy(isTorchEnabled = !it.isTorchEnabled) }
    }

    fun updateZoom(zoom: Float) {
        _uiState.update { it.copy(linearZoom = zoom.coerceIn(0f, 1f)) }
    }

    fun updateConfig(transform: (DetectionConfig) -> DetectionConfig) {
        _uiState.update { state ->
            val updatedConfig = transform(state.config)
            val stillLocked = if (!updatedConfig.enableShakeAutoLock) {
                lastFrameShakeLocked = false
                simShakeLocked = false
                simStableSinceMs = null
                false
            } else {
                state.isShakeLocked
            }
            val metrics = rateCalculator.computeMetrics(
                nowMs = SystemClock.elapsedRealtime(),
                config = updatedConfig,
                isPaused = state.isPaused,
                isCalibrating = if (state.isSimulationMode) false else lastFrameCalibrating,
                isCameraShaking = if (state.isSimulationMode) simShakeBurstFrames > 0 else lastFrameShaking,
                isShakeLocked = stillLocked
            )
            state.copy(
                config = updatedConfig,
                metrics = metrics,
                isShakeLocked = stillLocked,
                shakeSettleProgress = if (stillLocked) state.shakeSettleProgress else 0f
            )
        }
    }

    fun setSettingsOpen(open: Boolean) {
        _uiState.update { it.copy(isSettingsOpen = open) }
    }

    fun toggleSimulationMode() {
        val nextSim = !_uiState.value.isSimulationMode
        simulationJob?.cancel()
        simulationJob = null
        rateCalculator.reset()
        synchronized(waveformBuffer) { waveformBuffer.clear() }
        lastFrameCalibrating = !nextSim
        lastFrameShaking = false
        lastFrameShakeLocked = false
        simShakeLocked = false
        simStableSinceMs = null
        simShakeBurstFrames = 0

        _uiState.update {
            it.copy(
                isSimulationMode = nextSim,
                metrics = DripMetrics(
                    status = if (nextSim) MonitorStatus.WAITING else MonitorStatus.CALIBRATING
                ),
                waveform = emptyList(),
                fps = if (nextSim) 30 else 0,
                isShakeLocked = false,
                shakeSettleProgress = 0f
            )
        }

        if (nextSim) {
            startSimulationLoop()
        }
    }

    fun updateSimulatedRate(rate: Int) {
        _uiState.update { it.copy(simulatedTargetRate = rate.coerceIn(10, 150)) }
    }

    private fun startSimulationLoop() {
        simulationJob = viewModelScope.launch {
            var nextDropAtMs = SystemClock.elapsedRealtime() + 800L
            var pulseRemainingFrames = 0
            var phase = 0f

            while (true) {
                delay(33L) // ~30 FPS
                val state = _uiState.value
                if (!state.isSimulationMode) break
                if (state.isPaused) continue

                val now = SystemClock.elapsedRealtime()
                val threshold = 13.0f - state.config.sensitivity * 6.0f
                val shakingNow = simShakeBurstFrames > 0
                if (simShakeBurstFrames > 0) {
                    simShakeBurstFrames--
                }

                var settleProgress = 0f
                if (simShakeLocked) {
                    if (shakingNow) {
                        simStableSinceMs = null
                    } else if (state.config.shakeLockAutoUnlock) {
                        val started = simStableSinceMs ?: now.also { simStableSinceMs = it }
                        val requiredMs = (state.config.shakeSettleSeconds * 1000f).toLong().coerceAtLeast(500L)
                        val elapsed = (now - started).coerceAtLeast(0L)
                        settleProgress = (elapsed.toFloat() / requiredMs.toFloat()).coerceIn(0f, 1f)
                        if (elapsed >= requiredMs) {
                            simShakeLocked = false
                            simStableSinceMs = null
                            rateCalculator.notifyResumed(now)
                            nextDropAtMs = now + 500L
                        }
                    }
                }

                var dropNow = false
                if (!simShakeLocked && !shakingNow && now >= nextDropAtMs) {
                    dropNow = true
                    pulseRemainingFrames = 3
                    rateCalculator.recordDrop(now)
                    val baseIntervalMs = (60_000f / state.simulatedTargetRate).toLong()
                    val jitter = Random.nextLong(-45L, 46L)
                    nextDropAtMs = now + (baseIntervalMs + jitter).coerceAtLeast(250L)
                }

                phase += 0.25f
                val baselineNoise = 1.6f + 0.4f * sin(phase) + Random.nextFloat() * 0.6f
                val energy = when {
                    shakingNow -> threshold + 9f + Random.nextFloat() * 7f
                    dropNow -> threshold + 12f + Random.nextFloat() * 4f
                    pulseRemainingFrames > 0 -> {
                        pulseRemainingFrames--
                        threshold * (0.55f + 0.25f * pulseRemainingFrames)
                    }
                    else -> baselineNoise
                }

                val sample = WaveformSample(
                    energy = energy,
                    threshold = threshold,
                    isDrop = dropNow,
                    isShaking = shakingNow || simShakeLocked
                )
                val snapshot = synchronized(waveformBuffer) {
                    if (waveformBuffer.size >= MAX_WAVEFORM_SAMPLES) {
                        waveformBuffer.removeFirst()
                    }
                    waveformBuffer.addLast(sample)
                    waveformBuffer.toList()
                }

                val metrics = rateCalculator.computeMetrics(
                    nowMs = now,
                    config = state.config,
                    isPaused = false,
                    isCalibrating = false,
                    isCameraShaking = shakingNow,
                    isShakeLocked = simShakeLocked
                )

                _uiState.update {
                    it.copy(
                        metrics = metrics,
                        waveform = snapshot,
                        fps = 30,
                        dropFlashCounter = it.dropFlashCounter + if (dropNow) 1 else 0,
                        isShakeLocked = simShakeLocked,
                        shakeSettleProgress = settleProgress
                    )
                }
                alertController.onStatusUpdated(metrics.status, state.config)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        simulationJob?.cancel()
        alertController.release()
    }

    companion object {
        private const val MAX_WAVEFORM_SAMPLES = 90
    }
}
