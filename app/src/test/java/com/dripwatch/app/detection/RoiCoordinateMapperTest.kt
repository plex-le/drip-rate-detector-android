package com.dripwatch.app.detection

import org.junit.Assert.assertEquals
import org.junit.Test

class RoiCoordinateMapperTest {

    @Test
    fun mapsCenterAccuratelyAcrossAllRotations() {
        for (rot in listOf(0, 90, 180, 270)) {
            val pt = RoiCoordinateMapper.previewNormToBufferPixel(
                px = 0.5f,
                py = 0.5f,
                previewWidth = 1080,
                previewHeight = 2400,
                bufferWidth = 640,
                bufferHeight = 480,
                rotationDegrees = rot
            )
            assertEquals("Center X for rot=$rot", 320, pt.x, 1)
            assertEquals("Center Y for rot=$rot", 240, pt.y, 1)
        }
    }

    @Test
    fun mapsPortrait90DegreeTopLeftToRawBottomLeftWhenAspectMatches() {
        // Buffer is 640x480 landscape; rotated 90 CW -> upright 480x640 (ratio 3:4).
        // Preview is 900x1200 (exact 3:4 match, no crop).
        val topLeft = RoiCoordinateMapper.previewNormToBufferPixel(
            px = 0f,
            py = 0f,
            previewWidth = 900,
            previewHeight = 1200,
            bufferWidth = 640,
            bufferHeight = 480,
            rotationDegrees = 90
        )
        assertEquals(0, topLeft.x)
        assertEquals(479, topLeft.y)

        val topRight = RoiCoordinateMapper.previewNormToBufferPixel(
            px = 1f,
            py = 0f,
            previewWidth = 900,
            previewHeight = 1200,
            bufferWidth = 640,
            bufferHeight = 480,
            rotationDegrees = 90
        )
        assertEquals(0, topRight.x)
        assertEquals(0, topRight.y)
    }

    private fun assertEquals(msg: String, expected: Int, actual: Int, tolerance: Int) {
        org.junit.Assert.assertTrue(
            "$msg: expected $expected +/- $tolerance but got $actual",
            kotlin.math.abs(expected - actual) <= tolerance
        )
    }
}
