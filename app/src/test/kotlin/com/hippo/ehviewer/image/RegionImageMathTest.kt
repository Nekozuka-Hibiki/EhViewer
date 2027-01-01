package com.hippo.ehviewer.image

import android.media.ExifInterface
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
        // Online 1280 and regular pages stay on the native Coil path.
        assertFalse(RegionImage.shouldUseRegion(1280, 1810))
        assertFalse(RegionImage.shouldUseRegion(2000, 3000))
        assertFalse(RegionImage.shouldUseRegion(4096, 2048))
        // >4096 edge or >8MP area route to tiled region decode.
        assertTrue(RegionImage.shouldUseRegion(4097, 1000))
        assertTrue(RegionImage.shouldUseRegion(1280, 5000))
        assertTrue(RegionImage.shouldUseRegion(3000, 4000))
        assertTrue(RegionImage.shouldUseRegion(3000, 4200))
        assertFalse(RegionImage.shouldUseRegion(0, 100))
    }

    @Test
    fun normalOrientationCheckAcceptsUndefinedAndNormalOnly() {
        assertTrue(RegionImage.isNormalOrientation(ExifInterface.ORIENTATION_UNDEFINED))
        assertTrue(RegionImage.isNormalOrientation(ExifInterface.ORIENTATION_NORMAL))
        assertFalse(RegionImage.isNormalOrientation(ExifInterface.ORIENTATION_ROTATE_90))
        assertFalse(RegionImage.isNormalOrientation(ExifInterface.ORIENTATION_ROTATE_180))
        assertFalse(RegionImage.isNormalOrientation(ExifInterface.ORIENTATION_FLIP_HORIZONTAL))
    }

    @Test
    fun fallbackDecodeSizeCapsEdgeAndAreaWhileKeepingAspect() {
        val (w1, h1) = Image.computeFallbackDecodeSize(6000, 8000)
        assertTrue(maxOf(w1, h1) <= RegionImage.SOURCE_EDGE_LIMIT)
        assertTrue(w1.toLong() * h1 <= RegionImage.REGION_AREA_LIMIT)

        val (w2, h2) = Image.computeFallbackDecodeSize(1280, 5000)
        assertEquals(4096, h2)
        assertEquals(1048, w2)

        val (w3, h3) = Image.computeFallbackDecodeSize(1280, 1800)
        assertEquals(1280, w3)
        assertEquals(1800, h3)
    }

    private fun webPHeader(fourCC: String = "VP8X", vp8xFlags: Int = 0) = ByteArray(64).apply {
        "RIFF".forEachIndexed { i, c -> this[i] = c.code.toByte() }
        "WEBP".forEachIndexed { i, c -> this[8 + i] = c.code.toByte() }
        fourCC.forEachIndexed { i, c -> this[12 + i] = c.code.toByte() }
        this[16] = 10
        this[20] = vp8xFlags.toByte()
    }
}
