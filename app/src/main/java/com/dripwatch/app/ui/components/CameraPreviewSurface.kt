package com.dripwatch.app.ui.components

import android.util.Size
import android.view.ViewGroup
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dripwatch.app.camera.CameraDripAnalyzer
import com.dripwatch.app.detection.DetectionConfig
import com.dripwatch.app.detection.FrameAnalysisResult
import com.dripwatch.app.detection.NormalizedRect
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@Composable
fun CameraPreviewSurface(
    roi: NormalizedRect,
    config: DetectionConfig,
    isPaused: Boolean,
    isTorchEnabled: Boolean,
    linearZoom: Float,
    resetTrigger: Int,
    unlockTrigger: Int,
    onFrameAnalyzed: (FrameAnalysisResult, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val analyzer = remember {
        CameraDripAnalyzer(onFrameAnalyzed = onFrameAnalyzed)
    }

    var camera by remember { mutableStateOf<Camera?>(null) }
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }

    // Synchronize reactive parameters into the analyzer and camera controls
    LaunchedEffect(roi) {
        analyzer.updateRoi(roi)
        // Auto-focus on the center of the ROI box so the drip chamber stays crisp
        val pv = previewViewRef
        val cam = camera
        if (pv != null && cam != null && pv.width > 0 && pv.height > 0) {
            runCatching {
                val point = pv.meteringPointFactory.createPoint(
                    roi.centerX * pv.width,
                    roi.centerY * pv.height
                )
                val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                    .setAutoCancelDuration(4, TimeUnit.SECONDS)
                    .build()
                cam.cameraControl.startFocusAndMetering(action)
            }
        }
    }

    LaunchedEffect(config) {
        analyzer.updateConfig(config)
    }

    LaunchedEffect(isPaused) {
        analyzer.setPaused(isPaused)
    }

    LaunchedEffect(resetTrigger) {
        if (resetTrigger > 0) {
            analyzer.requestDetectorReset()
        }
    }

    LaunchedEffect(unlockTrigger) {
        if (unlockTrigger > 0) {
            analyzer.requestUnlockShakeLock()
        }
    }

    LaunchedEffect(isTorchEnabled, camera) {
        val cam = camera ?: return@LaunchedEffect
        if (cam.cameraInfo.hasFlashUnit()) {
            cam.cameraControl.enableTorch(isTorchEnabled)
        }
    }

    LaunchedEffect(linearZoom, camera) {
        camera?.cameraControl?.setLinearZoom(linearZoom.coerceIn(0f, 1f))
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { camera?.cameraControl?.enableTorch(false) }
            analysisExecutor.shutdown()
        }
    }

    AndroidView(
        modifier = modifier.onSizeChanged { size ->
            analyzer.updatePreviewSize(size.width, size.height)
        },
        factory = { ctx ->
            PreviewView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                previewViewRef = this

                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                cameraProviderFuture.addListener(
                    {
                        runCatching {
                            val cameraProvider = cameraProviderFuture.get()
                            val preview = Preview.Builder().build().also {
                                it.surfaceProvider = surfaceProvider
                            }

                            val resolutionSelector = ResolutionSelector.Builder()
                                .setResolutionStrategy(
                                    ResolutionStrategy(
                                        Size(640, 480),
                                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                    )
                                )
                                .build()

                            val imageAnalysis = ImageAnalysis.Builder()
                                .setResolutionSelector(resolutionSelector)
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                                .build()
                                .also { analysis ->
                                    analysis.setAnalyzer(analysisExecutor, analyzer)
                                }

                            cameraProvider.unbindAll()
                            camera = cameraProvider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                imageAnalysis
                            )
                        }
                    },
                    ContextCompat.getMainExecutor(ctx)
                )
            }
        }
    )
}
