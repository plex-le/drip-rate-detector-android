package com.dripwatch.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dripwatch.app.detection.WaveformSample
import com.dripwatch.app.ui.theme.AmberWarn
import com.dripwatch.app.ui.theme.CoralAlert
import com.dripwatch.app.ui.theme.CyanAccent
import com.dripwatch.app.ui.theme.EmeraldOk
import com.dripwatch.app.ui.theme.SlateMuted
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun SignalWaveformCard(
    samples: List<WaveformSample>,
    fps: Int,
    stabilityScore: Float,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x99060E17))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "液滴光学信号波形",
                color = SlateMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "稳定度 ${(stabilityScore * 100).roundToInt()}%",
                    color = if (stabilityScore >= 0.65f) EmeraldOk else SlateMuted,
                    fontSize = 11.sp
                )
                Text(
                    text = "${fps} FPS",
                    color = CyanAccent.copy(alpha = 0.85f),
                    fontSize = 11.sp
                )
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(top = 6.dp)
        ) {
            val w = size.width
            val h = size.height
            if (samples.size < 2) {
                drawLine(
                    color = SlateMuted.copy(alpha = 0.25f),
                    start = Offset(0f, h * 0.7f),
                    end = Offset(w, h * 0.7f),
                    strokeWidth = 1.dp.toPx()
                )
                return@Canvas
            }

            val maxVal = max(
                24f,
                samples.maxOf { max(it.energy, it.threshold) } * 1.18f
            )
            val stepX = w / (samples.size - 1).coerceAtLeast(1)

            // Draw shake warning vertical bands
            samples.forEachIndexed { i, sample ->
                if (sample.isShaking) {
                    val x = i * stepX
                    drawLine(
                        color = CoralAlert.copy(alpha = 0.22f),
                        start = Offset(x, 0f),
                        end = Offset(x, h),
                        strokeWidth = stepX.coerceAtLeast(2f)
                    )
                }
            }

            // Adaptive threshold dashed line
            val thresholdPath = Path()
            samples.forEachIndexed { i, s ->
                val x = i * stepX
                val y = h - (s.threshold / maxVal).coerceIn(0f, 1f) * h
                if (i == 0) thresholdPath.moveTo(x, y) else thresholdPath.lineTo(x, y)
            }
            drawPath(
                path = thresholdPath,
                color = AmberWarn.copy(alpha = 0.7f),
                style = Stroke(
                    width = 1.2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                )
            )

            // Signal energy waveform + subtle gradient fill
            val linePath = Path()
            val fillPath = Path()
            samples.forEachIndexed { i, s ->
                val x = i * stepX
                val y = h - (s.energy / maxVal).coerceIn(0f, 1f) * h
                if (i == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, h)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo((samples.size - 1) * stepX, h)
            fillPath.close()

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(CyanAccent.copy(alpha = 0.28f), Color.Transparent)
                )
            )
            drawPath(
                path = linePath,
                color = CyanAccent,
                style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
            )

            // Highlight detected drop triggers with bright markers
            samples.forEachIndexed { i, s ->
                if (s.isDrop) {
                    val x = i * stepX
                    val y = h - (s.energy / maxVal).coerceIn(0f, 1f) * h
                    drawCircle(
                        color = EmeraldOk,
                        radius = 4.dp.toPx(),
                        center = Offset(x, y)
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 1.8.dp.toPx(),
                        center = Offset(x, y)
                    )
                }
            }
        }
    }
}
