package com.dripwatch.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.dripwatch.app.detection.MonitorStatus
import com.dripwatch.app.detection.NormalizedRect
import com.dripwatch.app.ui.theme.AmberWarn
import com.dripwatch.app.ui.theme.CoralAlert
import com.dripwatch.app.ui.theme.CyanAccent
import com.dripwatch.app.ui.theme.EmeraldOk
import kotlin.math.hypot

private enum class DragMode {
    NONE,
    MOVE,
    RESIZE_BOTTOM_RIGHT
}

@Composable
fun RoiOverlay(
    roi: NormalizedRect,
    status: MonitorStatus,
    dropFlashCounter: Int,
    isLocked: Boolean,
    isSimulationMode: Boolean,
    simulatedRate: Int,
    onRoiChanged: (NormalizedRect) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentRoi by rememberUpdatedState(roi)
    val lockedState by rememberUpdatedState(isLocked)
    var dragMode by remember { mutableStateOf(DragMode.NONE) }

    // Subtle expanding pulse flash whenever a drop is detected
    val pulseAlpha = remember { Animatable(0f) }
    LaunchedEffect(dropFlashCounter) {
        if (dropFlashCounter > 0) {
            pulseAlpha.snapTo(0.85f)
            pulseAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
            )
        }
    }

    // Animated falling drop when Simulation Mode is enabled
    val simTransition = rememberInfiniteTransition(label = "simDrop")
    val periodMs = (60_000 / simulatedRate.coerceIn(10, 150)).coerceAtLeast(350)
    val simProgress by simTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = periodMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "simDropProgress"
    )

    val frameColor = when (status) {
        MonitorStatus.NORMAL -> EmeraldOk
        MonitorStatus.TOO_FAST, MonitorStatus.STALLED -> CoralAlert
        MonitorStatus.TOO_SLOW, MonitorStatus.UNSTABLE_CAMERA, MonitorStatus.SHAKE_LOCKED -> AmberWarn
        else -> CyanAccent
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset ->
                        if (lockedState) {
                            dragMode = DragMode.NONE
                            return@detectDragGestures
                        }
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val r = currentRoi
                        val leftPx = r.left * w
                        val topPx = r.top * h
                        val rightPx = r.right * w
                        val bottomPx = r.bottom * h

                        val handleDist = hypot(offset.x - rightPx, offset.y - bottomPx)
                        val handleHitRadius = 42.dp.toPx()

                        dragMode = when {
                            handleDist <= handleHitRadius -> DragMode.RESIZE_BOTTOM_RIGHT
                            offset.x in leftPx..rightPx && offset.y in topPx..bottomPx -> DragMode.MOVE
                            else -> DragMode.NONE
                        }
                    },
                    onDragEnd = { dragMode = DragMode.NONE },
                    onDragCancel = { dragMode = DragMode.NONE },
                    onDrag = { change, dragAmount ->
                        if (lockedState || dragMode == DragMode.NONE) return@detectDragGestures
                        change.consume()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val dx = dragAmount.x / w
                        val dy = dragAmount.y / h
                        val r = currentRoi

                        val updated = when (dragMode) {
                            DragMode.MOVE -> NormalizedRect(
                                left = r.left + dx,
                                top = r.top + dy,
                                right = r.right + dx,
                                bottom = r.bottom + dy
                            ).clamped()
                            DragMode.RESIZE_BOTTOM_RIGHT -> NormalizedRect(
                                left = r.left,
                                top = r.top,
                                right = (r.right + dx).coerceAtLeast(r.left + 0.12f),
                                bottom = (r.bottom + dy).coerceAtLeast(r.top + 0.12f)
                            ).clamped(minSize = 0.12f)
                            DragMode.NONE -> r
                        }
                        onRoiChanged(updated)
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val left = roi.left * size.width
            val top = roi.top * size.height
            val width = roi.width * size.width
            val height = roi.height * size.height
            val right = left + width
            val bottom = top + height

            // 1. Dim outside ROI so the drip chamber stands out visually
            val cutoutPath = Path().apply {
                addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        left = left,
                        top = top,
                        right = right,
                        bottom = bottom,
                        cornerRadius = CornerRadius(14.dp.toPx())
                    )
                )
            }
            clipPath(cutoutPath, clipOp = ClipOp.Difference) {
                drawRect(color = Color.Black.copy(alpha = if (isLocked) 0.56f else 0.45f))
            }

            // 2. Locked tint or drop detection flash glow inside ROI border
            if (isLocked) {
                drawRoundRect(
                    color = AmberWarn.copy(alpha = 0.12f),
                    topLeft = Offset(left, top),
                    size = Size(width, height),
                    cornerRadius = CornerRadius(14.dp.toPx())
                )
            } else if (pulseAlpha.value > 0.01f) {
                drawRoundRect(
                    color = frameColor.copy(alpha = pulseAlpha.value * 0.28f),
                    topLeft = Offset(left, top),
                    size = Size(width, height),
                    cornerRadius = CornerRadius(14.dp.toPx())
                )
            }

            // 3. Border + dashed horizontal drop-crossing reference line
            drawRoundRect(
                color = frameColor.copy(alpha = if (isLocked) 0.85f else 0.45f),
                topLeft = Offset(left, top),
                size = Size(width, height),
                cornerRadius = CornerRadius(14.dp.toPx()),
                style = Stroke(
                    width = if (isLocked) 2.2.dp.toPx() else 1.5.dp.toPx(),
                    pathEffect = if (isLocked) PathEffect.dashPathEffect(floatArrayOf(14f, 8f)) else null
                )
            )
            drawLine(
                color = frameColor.copy(alpha = 0.45f),
                start = Offset(left + 12.dp.toPx(), top + height * 0.5f),
                end = Offset(right - 12.dp.toPx(), top + height * 0.5f),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))
            )

            // 4. Crisp corner reticle brackets
            val bracketLen = 22.dp.toPx().coerceAtMost(width * 0.35f).coerceAtMost(height * 0.35f)
            val strokeW = 3.5.dp.toPx()
            val bracketStroke = Stroke(width = strokeW, cap = StrokeCap.Round)

            // Top-left
            drawLine(frameColor, Offset(left, top + bracketLen), Offset(left, top), strokeW, StrokeCap.Round)
            drawLine(frameColor, Offset(left, top), Offset(left + bracketLen, top), strokeW, StrokeCap.Round)
            // Top-right
            drawLine(frameColor, Offset(right - bracketLen, top), Offset(right, top), strokeW, StrokeCap.Round)
            drawLine(frameColor, Offset(right, top), Offset(right, top + bracketLen), strokeW, StrokeCap.Round)
            // Bottom-left
            drawLine(frameColor, Offset(left, bottom - bracketLen), Offset(left, bottom), strokeW, StrokeCap.Round)
            drawLine(frameColor, Offset(left, bottom), Offset(left + bracketLen, bottom), strokeW, StrokeCap.Round)

            if (isLocked) {
                // Bottom-right locked corner bracket instead of resize knob
                drawLine(frameColor, Offset(right - bracketLen, bottom), Offset(right, bottom), strokeW, StrokeCap.Round)
                drawLine(frameColor, Offset(right, bottom - bracketLen), Offset(right, bottom), strokeW, StrokeCap.Round)
            } else {
                // Bottom-right resize handle
                drawCircle(
                    color = frameColor,
                    radius = 9.dp.toPx(),
                    center = Offset(right, bottom)
                )
                drawCircle(
                    color = Color(0xFF070D14),
                    radius = 4.dp.toPx(),
                    center = Offset(right, bottom),
                    style = bracketStroke
                )
            }

            // 5. Visual falling droplet in simulation mode (paused visually while shake-locked)
            if (isSimulationMode && !isLocked) {
                val dropX = left + width * 0.5f
                val dropY = top + 16.dp.toPx() + simProgress * (height - 32.dp.toPx())
                drawCircle(
                    color = CyanAccent.copy(alpha = 0.9f),
                    radius = 7.dp.toPx(),
                    center = Offset(dropX, dropY)
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.7f),
                    radius = 2.5.dp.toPx(),
                    center = Offset(dropX - 2.dp.toPx(), dropY - 2.dp.toPx())
                )
            }
        }
    }
}
