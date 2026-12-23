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

    private var simulationJob: Job? = null

    init {
        // Periodic refresh to update elapsed seconds and detect stalled/empty infusion
        viewModelScope.launch {
            while (true) {
                delay(500L)
                val state = _uiState.value
                if (!state.isPaused) {
                    val now = SystemClock.elapsedRealtime()
                    val updated = rateCalculator.computeMetrics(
                        nowMs = now,
                        config = state.config,
                        isPaused = false,
                        isCalibrating = if (state.isSimulationMode) false else lastFrameCalibrating,
                        isCameraShaking = if (state.isSimulationMode) false else lastFrameShaking
                    )
                    _uiState.update { it.copy(metrics = updated) }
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

        lastFrameCalibrating = result.isCalibrating
        lastFrameShaking = result.isCameraShaking

        var dropIncrement = 0
        if (result.dropDetected) {
            rateCalculator.recordDrop(result.timestampMs)
            dropIncrement = 1
        }

        val sample = WaveformSample(
            energy = result.roiEnergy,
            threshold = result.adaptiveThreshold,
            isDrop = result.dropDetected,
            isShaking = result.isCameraShaking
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
            isCameraShaking = result.isCameraShaking
        )

        _uiState.update { state ->
            state.copy(
                metrics = metrics,
                waveform = snapshot,
                fps = fps,
                dropFlashCounter = state.dropFlashCounter + dropIncrement
            )
        }
        alertController.onStatusUpdated(metrics.status, current.config)
    }

    /**
     * Allows manual tap-to-count verification/calibration alongside or independent of camera detection.
     */
    fun recordManualDrop() {
        val state = _uiState.value
        if (state.isPaused) return
        val now = SystemClock.elapsedRealtime()
        rateCalculator.recordDrop(now)
        lastFrameCalibrating = false
        val metrics = rateCalculator.computeMetrics(
            nowMs = now,
            config = state.config,
            isPaused = false,
            isCalibrating = false,
            isCameraShaking = false
        )
        _uiState.update {
            it.copy(
                metrics = metrics,
                dropFlashCounter = it.dropFlashCounter + 1
            )
        }
    }

    fun updateRoi(newRoi: NormalizedRect) {
        _uiState.update { it.copy(roi = newRoi.clamped()) }
    }

    fun resetRoiToDefault() {
        _uiState.update { it.copy(roi = NormalizedRect.DEFAULT_DRIP_CHAMBER) }
    }

    fun togglePause() {
        _uiState.update { state ->
            val nextPaused = !state.isPaused
            val metrics = rateCalculator.computeMetrics(
                nowMs = SystemClock.elapsedRealtime(),
                config = state.config,
                isPaused = nextPaused,
                isCalibrating = lastFrameCalibrating,
                isCameraShaking = false
            )
            state.copy(isPaused = nextPaused, metrics = metrics)
        }
    }

    fun resetSession() {
        rateCalculator.reset()
        synchronized(waveformBuffer) { waveformBuffer.clear() }
        lastFrameCalibrating = !_uiState.value.isSimulationMode
        lastFrameShaking = false
        _uiState.update { state ->
            state.copy(
                metrics = DripMetrics(
                    status = if (state.isPaused) MonitorStatus.PAUSED
                    else if (state.isSimulationMode) MonitorStatus.WAITING
                    else MonitorStatus.CALIBRATING
                ),
                waveform = emptyList(),
                dropFlashCounter = 0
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
            val metrics = rateCalculator.computeMetrics(
                nowMs = SystemClock.elapsedRealtime(),
                config = updatedConfig,
                isPaused = state.isPaused,
                isCalibrating = if (state.isSimulationMode) false else lastFrameCalibrating,
                isCameraShaking = if (state.isSimulationMode) false else lastFrameShaking
            )
            state.copy(config = updatedConfig, metrics = metrics)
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

        _uiState.update {
            it.copy(
                isSimulationMode = nextSim,
                metrics = DripMetrics(
                    status = if (nextSim) MonitorStatus.WAITING else MonitorStatus.CALIBRATING
                ),
                waveform = emptyList(),
                fps = if (nextSim) 30 else 0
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
                var dropNow = false
                if (now >= nextDropAtMs) {
                    dropNow = true
                    pulseRemainingFrames = 3
                    rateCalculator.recordDrop(now)
                    val baseIntervalMs = (60_000f / state.simulatedTargetRate).toLong()
                    val jitter = Random.nextLong(-45L, 46L)
                    nextDropAtMs = now + (baseIntervalMs + jitter).coerceAtLeast(250L)
                }

                phase += 0.25f
                val baselineNoise = 1.6f + 0.4f * sin(phase) + Random.nextFloat() * 0.6f
                val threshold = 13.0f - state.config.sensitivity * 6.0f
                val energy = when {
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
                    isShaking = false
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
                    isCameraShaking = false
                )

                _uiState.update {
                    it.copy(
                        metrics = metrics,
                        waveform = snapshot,
                        fps = 30,
                        dropFlashCounter = it.dropFlashCounter + if (dropNow) 1 else 0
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
