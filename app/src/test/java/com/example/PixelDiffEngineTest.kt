package com.example

import com.example.alignment.ImageAligner
import com.example.domain.model.ComparisonSettings
import com.example.processing.CumulativeChangeMap
import com.example.processing.DimensionNormalizer
import com.example.processing.FrameComparisonPipeline
import com.example.processing.PixelBuffer
import com.example.processing.PixelDiffEngine
import com.example.processing.RegionDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelDiffEngineTest {

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun solidBuffer(w: Int, h: Int, r: Int, g: Int, b: Int): PixelBuffer {
        val color = argb(r, g, b)
        return PixelBuffer(w, h, IntArray(w * h) { color })
    }

    @Test
    fun `identical images produce zero changed pixels and zero max difference`() {
        val ref = solidBuffer(32, 24, 120, 140, 160)
        val comp = solidBuffer(32, 24, 120, 140, 160)

        val result = PixelDiffEngine.compare(ref, comp, threshold = 25)

        assertEquals(0, result.changedPixels)
        assertEquals(32 * 24, result.totalPixels)
        assertEquals(0.0, result.changedPercentage, 1e-6)
        assertEquals(0.0, result.averageDifference, 1e-6)
        assertEquals(0, result.maxDifference)
        assertTrue(result.binaryMask.all { it.toInt() == 0 })
    }

    @Test
    fun `single pixel change is detected accurately`() {
        val ref = solidBuffer(10, 10, 50, 50, 50)
        val comp = solidBuffer(10, 10, 50, 50, 50)
        comp.pixels[5 * 10 + 4] = argb(50, 100, 50) // G diff = 50 > 25

        val result = PixelDiffEngine.compare(ref, comp, threshold = 25)

        assertEquals(1, result.changedPixels)
        assertEquals(1.0, result.changedPercentage, 1e-6)
        assertEquals(50, result.maxDifference)
        assertEquals(0.5, result.averageDifference, 1e-6)
        assertEquals(1, result.binaryMask[5 * 10 + 4].toInt())
        assertEquals(50, result.rawDiffValues[5 * 10 + 4].toInt() and 0xFF)
    }

    @Test
    fun `threshold boundaries follow strict greater-than rule`() {
        val ref = solidBuffer(4, 1, 100, 100, 100)
        val comp = PixelBuffer(
            4, 1,
            intArrayOf(
                argb(125, 100, 100), // diff = 25 (equal to threshold -> NOT changed)
                argb(126, 100, 100), // diff = 26 (greater than threshold -> CHANGED)
                argb(101, 100, 100), // diff = 1
                argb(255, 0, 0)      // diff = 155
            )
        )

        val at25 = PixelDiffEngine.compare(ref, comp, threshold = 25)
        assertEquals(2, at25.changedPixels)
        assertEquals(0, at25.binaryMask[0].toInt())
        assertEquals(1, at25.binaryMask[1].toInt())
        assertEquals(0, at25.binaryMask[2].toInt())
        assertEquals(1, at25.binaryMask[3].toInt())

        val at0 = PixelDiffEngine.compare(ref, comp, threshold = 0)
        assertEquals(4, at0.changedPixels)

        val at255 = PixelDiffEngine.compare(ref, comp, threshold = 255)
        assertEquals(0, at255.changedPixels)
        assertEquals(155, at255.maxDifference)
    }

    @Test
    fun `rgb channel differences use maximum channel delta`() {
        val ref = PixelBuffer(3, 1, intArrayOf(argb(10, 20, 30), argb(200, 200, 200), argb(0, 0, 0)))
        val comp = PixelBuffer(3, 1, intArrayOf(argb(40, 25, 31), argb(200, 170, 200), argb(5, 5, 255)))

        val result = PixelDiffEngine.compare(ref, comp, threshold = 25)

        // Pixel 0: max(30, 5, 1) = 30
        // Pixel 1: max(0, 30, 0) = 30
        // Pixel 2: max(5, 5, 255) = 255
        assertEquals(30, result.rawDiffValues[0].toInt() and 0xFF)
        assertEquals(30, result.rawDiffValues[1].toInt() and 0xFF)
        assertEquals(255, result.rawDiffValues[2].toInt() and 0xFF)
        assertEquals(3, result.changedPixels)
        assertEquals(255, result.maxDifference)
    }

    @Test
    fun `resolution mismatches normalize comparison to reference without mutating reference`() {
        val ref = solidBuffer(20, 10, 80, 80, 80)
        val largeComp = solidBuffer(40, 20, 80, 80, 80)
        // Paint a solid block in top-left quadrant of largeComp (0..19, 0..9)
        for (y in 0 until 10) {
            for (x in 0 until 20) {
                largeComp.pixels[y * 40 + x] = argb(220, 80, 80)
            }
        }

        val normalized = DimensionNormalizer.normalizeToMatch(largeComp, ref.width, ref.height)
        assertEquals(20, normalized.width)
        assertEquals(10, normalized.height)

        val diff = PixelDiffEngine.compare(ref, normalized, threshold = 25)
        assertTrue(diff.changedPixels in 35..65)
        // Reference remains untouched
        assertTrue(ref.pixels.all { it == argb(80, 80, 80) })
    }

    @Test
    fun `cumulative mask preserves temporary changes via logical OR and tracks earliest timestamp`() {
        val map = CumulativeChangeMap(10, 10)
        val maskFrame1 = ByteArray(100)
        maskFrame1[11] = 1
        maskFrame1[12] = 1

        val maskFrame2 = ByteArray(100) // Pixel 11 & 12 reverted back to 0, pixel 55 changed
        maskFrame2[55] = 1

        map.accumulate(maskFrame1, timestampMs = 1000L)
        assertEquals(2, map.cumulativeChangedPixels)

        map.accumulate(maskFrame2, timestampMs = 2500L)
        assertEquals(3, map.cumulativeChangedPixels)
        assertEquals(3.0, map.cumulativePercentage, 1e-6)
        assertEquals(1000L, map.firstDetectionTimestampMs[11])
        assertEquals(2500L, map.firstDetectionTimestampMs[55])

        val restored = CumulativeChangeMap.fromCompressedBytes(map.toCompressedBytes())
        assertEquals(3, restored.cumulativeChangedPixels)
        assertEquals(1000L, restored.firstDetectionTimestampMs[11])
        assertEquals(2500L, restored.firstDetectionTimestampMs[55])
    }

    @Test
    fun `region detector filters by minRegionSizePixels and respects bounds`() {
        val mask = ByteArray(20 * 20)
        // 3x3 block = 9 pixels
        for (y in 2..4) for (x in 3..5) mask[y * 20 + x] = 1
        // 1 isolated pixel
        mask[15 * 20 + 15] = 1

        val regions = RegionDetector(20, 20).detectRegions(
            binaryMask = mask,
            width = 20,
            height = 20,
            minRegionSizePixels = 5,
            sensitivity = 0.5f,
            timestampMs = 400L
        )

        assertEquals(1, regions.size)
        assertEquals(9, regions[0].pixelCount)
        assertEquals(3, regions[0].minX)
        assertEquals(2, regions[0].minY)
        assertEquals(5, regions[0].maxX)
        assertEquals(4, regions[0].maxY)
        assertEquals(400L, regions[0].firstDetectedTimestampMs)
    }

    @Test
    fun `image aligner corrects small camera shift and reports failure on flat image`() {
        // Textured checkerboard/gradient image 80x80
        val w = 96
        val h = 96
        fun pattern(x: Int, y: Int): Int {
            val bg = ((x * 2 + y * 3) % 90) + 30
            val block1 = if (x in 24..44 && y in 20..50) 190 else bg
            val block2 = if (x in 52..76 && y in 40..72) 230 else block1
            val diag = if (kotlin.math.abs(x - y) < 4) 245 else block2
            return argb(diag, (diag * 3 / 4).coerceIn(0, 255), (255 - diag).coerceIn(0, 255))
        }
        val refPx = IntArray(w * h) { idx -> pattern(idx % w, idx / w) }
        val shiftX = 3
        val shiftY = -2
        val compPx = IntArray(w * h) { idx ->
            val x = ((idx % w) - shiftX).coerceIn(0, w - 1)
            val y = ((idx / w) - shiftY).coerceIn(0, h - 1)
            pattern(x, y)
        }

        val ref = PixelBuffer(w, h, refPx)
        val comp = PixelBuffer(w, h, compPx)
        val (aligned, result) = ImageAligner.alignComparisonToReference(ref, comp)

        assertTrue(result.attempted)
        assertTrue(result.success)
        assertEquals(shiftX, result.dx)
        assertEquals(shiftY, result.dy)

        val diffAfterAlign = PixelDiffEngine.compare(ref, aligned, threshold = 10)
        val diffWithoutAlign = PixelDiffEngine.compare(ref, comp, threshold = 10)
        assertTrue(diffAfterAlign.changedPixels < diffWithoutAlign.changedPixels)

        // Flat untextured image should cleanly fail alignment
        val flatRef = solidBuffer(64, 64, 128, 128, 128)
        val flatComp = solidBuffer(64, 64, 135, 135, 135)
        val (_, failResult) = ImageAligner.alignComparisonToReference(flatRef, flatComp)
        assertTrue(failResult.attempted)
        assertFalse(failResult.success)
        assertTrue(failResult.diagnosticMessage.contains("failed", ignoreCase = true))
    }

    @Test
    fun `pipeline integrates normalization and diff accurately`() {
        val ref = solidBuffer(40, 30, 100, 100, 100)
        val comp = solidBuffer(80, 60, 100, 100, 100)
        // Paint a 10x10 square in comp
        for (y in 20 until 30) {
            for (x in 20 until 30) {
                comp.pixels[y * 80 + x] = argb(200, 100, 100)
            }
        }
        val pipeline = FrameComparisonPipeline(
            referenceBuffer = ref,
            settings = ComparisonSettings(threshold = 25, minRegionSizePixels = 4)
        )
        val artifacts = pipeline.processFrame(frameIndex = 7, timestampMs = 1500L, rawComparisonFrame = comp)
        assertEquals(7, artifacts.stats.frameIndex)
        assertEquals(1500L, artifacts.stats.timestampMs)
        assertTrue(artifacts.stats.changedPixels > 0)
        assertTrue(artifacts.stats.detectedRegionCount >= 1)
    }
}
