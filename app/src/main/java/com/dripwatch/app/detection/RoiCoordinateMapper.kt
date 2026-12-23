package com.dripwatch.app.detection

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Maps normalized coordinates in a FILL_CENTER portrait PreviewView into
 * raw sensor image buffer coordinates accounting for aspect-ratio crop and sensor rotation.
 */
object RoiCoordinateMapper {

    data class BufferPoint(val x: Int, val y: Int)

    /**
     * Converts a normalized point ([px], [py]) in the PreviewView ([previewWidth] x [previewHeight])
     * into pixel coordinates in the raw ImageProxy buffer ([bufferWidth] x [bufferHeight])
     * whose clockwise rotation to upright is [rotationDegrees] (0, 90, 180, or 270).
     */
    fun previewNormToBufferPixel(
        px: Float,
        py: Float,
        previewWidth: Int,
        previewHeight: Int,
        bufferWidth: Int,
        bufferHeight: Int,
        rotationDegrees: Int
    ): BufferPoint {
        val rot = ((rotationDegrees % 360) + 360) % 360
        val uprightW = if (rot == 90 || rot == 270) bufferHeight.toFloat() else bufferWidth.toFloat()
        val uprightH = if (rot == 90 || rot == 270) bufferWidth.toFloat() else bufferHeight.toFloat()

        val ux: Float
        val uy: Float
        if (previewWidth > 0 && previewHeight > 0 && uprightW > 0f && uprightH > 0f) {
            val scale = max(previewWidth / uprightW, previewHeight / uprightH)
            val dispW = uprightW * scale
            val dispH = uprightH * scale
            val offsetX = (dispW - previewWidth) * 0.5f
            val offsetY = (dispH - previewHeight) * 0.5f
            ux = ((px * previewWidth + offsetX) / dispW).coerceIn(0f, 1f)
            uy = ((py * previewHeight + offsetY) / dispH).coerceIn(0f, 1f)
        } else {
            ux = px.coerceIn(0f, 1f)
            uy = py.coerceIn(0f, 1f)
        }

        val bx: Float
        val by: Float
        when (rot) {
            90 -> {
                bx = uy
                by = 1f - ux
            }
            180 -> {
                bx = 1f - ux
                by = 1f - uy
            }
            270 -> {
                bx = 1f - uy
                by = ux
            }
            else -> {
                bx = ux
                by = uy
            }
        }

        val x = (bx * (bufferWidth - 1)).roundToInt().coerceIn(0, max(0, bufferWidth - 1))
        val y = (by * (bufferHeight - 1)).roundToInt().coerceIn(0, max(0, bufferHeight - 1))
        return BufferPoint(x, y)
    }
}
