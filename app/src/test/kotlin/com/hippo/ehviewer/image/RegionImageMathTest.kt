package com.hippo.ehviewer.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionImageMathTest {
    @Test
    fun sampleSizeTracksZoomLevel() {
        // Base fit scale on a 20000px-wide image in a 1440px viewport.
        assertEquals(8, RegionImage.sampleSizeFor(0.072f))
        // 5x zoom -> effective scale 0.36 -> sampleSize 2.
        assertEquals(2, RegionImage.sampleSizeFor(0.36f))
        // 8x zoom -> effective scale 0.576 -> native pixels.
        assertEquals(1, RegionImage.sampleSizeFor(0.576f))
        assertEquals(1, RegionImage.sampleSizeFor(2f))
    }

    @Test
    fun sampleSizeHandlesDegenerateScale() {
        assertEquals(64, RegionImage.sampleSizeFor(0.001f))
        assertEquals(64, RegionImage.sampleSizeFor(0f))
        assertEquals(64, RegionImage.sampleSizeFor(Float.NaN))
    }

    @Test
    fun tileBoundsIncludeOverlapAndClampToEdges() {
        val interior = RegionImage.tileBounds(1, 1, 4, 5000, 5000)
        assertEquals(1016, interior.left)
        assertEquals(1016, interior.top)
        assertEquals(2056, interior.right)
        assertEquals(2056, interior.bottom)

        val corner = RegionImage.tileBounds(0, 0, 4, 5000, 5000)
        assertEquals(0, corner.left)
        assertEquals(0, corner.top)
        assertEquals(1032, corner.right)

        val edge = RegionImage.tileBounds(2, 0, 4, 2500, 5000)
        assertEquals(2040, edge.left)
        assertEquals(2500, edge.right)
    }

    @Test
    fun tileIndexRangeOnlyCoversRequestedSpan() {
        assertEquals(0..0, RegionImage.tileIndexRange(0f, 1024f, 5000))
        assertEquals(1..1, RegionImage.tileIndexRange(1024f, 1025f, 5000))
        assertEquals(0..1, RegionImage.tileIndexRange(0f, 2048f, 5000))
        assertEquals(1..2, RegionImage.tileIndexRange(1900f, 6000f, 2500))
        assertTrue(RegionImage.tileIndexRange(10f, 5f, 2500).isEmpty())
        assertTrue(RegionImage.tileIndexRange(3000f, 4000f, 2500).isEmpty())
    }

    @Test
    fun webPAnimationHeaderDetection() {
        assertTrue(RegionImage.isAnimatedWebPHeader(webPHeader(vp8xFlags = 0x02)))
        assertFalse(RegionImage.isAnimatedWebPHeader(webPHeader(vp8xFlags = 0x00)))
        assertTrue(RegionImage.isAnimatedWebPHeader(webPHeader(fourCC = "ANIM")))

        val wav = webPHeader().apply { this[8] = 'W'.code.toByte(); this[9] = 'A'.code.toByte(); this[10] = 'V'.code.toByte(); this[11] = 'E'.code.toByte() }
        assertFalse(RegionImage.isAnimatedWebPHeader(wav))
        assertFalse(RegionImage.isAnimatedWebPHeader(byteArrayOf(1, 2, 3)))
        assertFalse(RegionImage.isAnimatedWebPHeader(null))
    }

    @Test
    fun regionRoutingUsesFixedSafetyLimits() {
        // Online 1280 and regular original pages never enter the region path.
        assertFalse(RegionImage.shouldUseRegion(1280, 1810))
        assertFalse(RegionImage.shouldUseRegion(3000, 4000))
        assertFalse(RegionImage.shouldUseRegion(5000, 2500))
        // Fixed safety limits: >8192 edge or >16MP area route to region decode.
        assertTrue(RegionImage.shouldUseRegion(9000, 1000))
        assertTrue(RegionImage.shouldUseRegion(4000, 4200))
        assertFalse(RegionImage.shouldUseRegion(0, 100))
    }

    @Test
    fun detailPatchSampleKeepsPatchWithinPixelBudget() {
        // Small patch keeps the ideal sample size unchanged.
        assertEquals(2, DetailPatchLayer.computePatchSample(1800, 1800, 2))
        assertEquals(1, DetailPatchLayer.computePatchSample(2400, 3000, 1))
        // Oversized patch bumps power-of-two sample until within budget.
        val sampled = DetailPatchLayer.computePatchSample(6000, 8000, 1)
        assertTrue(sampled > 1)
        assertTrue((6000 / sampled).toLong() * (8000 / sampled).toLong() <= 10L * 1024 * 1024)
        assertEquals(4, DetailPatchLayer.computePatchSample(6000, 8000, 1))
    }

    private fun webPHeader(fourCC: String = "VP8X", vp8xFlags: Int = 0) = ByteArray(64).apply {
        "RIFF".forEachIndexed { i, c -> this[i] = c.code.toByte() }
        "WEBP".forEachIndexed { i, c -> this[8 + i] = c.code.toByte() }
        fourCC.forEachIndexed { i, c -> this[12 + i] = c.code.toByte() }
        this[16] = 10
        this[20] = vp8xFlags.toByte()
    }
}
