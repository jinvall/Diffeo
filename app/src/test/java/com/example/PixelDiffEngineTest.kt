package com.example

import com.example.alignment.ImageAligner
import com.example.alignment.MicroMotionAnalyzer
import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.ComparisonSettings
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.NormalizedRect
import com.example.domain.model.PixelBounds
import com.example.domain.model.RoiShapeType
import com.example.processing.CumulativeChangeMap
import com.example.processing.DimensionNormalizer
import com.example.processing.FrameComparisonPipeline
import com.example.processing.PixelBuffer
import com.example.processing.PixelDiffEngine
import com.example.processing.RegionDetector
import com.example.processing.RoiMaskHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class PixelDiffEngineTest {

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun solidBuffer(w: Int, h: Int, r: Int, g: Int, b: Int): PixelBuffer {
        val color = argb(r, g, b)
        return PixelBuffer(w, h, IntArray(w * h) { color })
    }

    private fun smoothTextureValue(x: Float, y: Float): Int {
        // Band-limited smooth multi-frequency pattern ideal for continuous sub-pixel bilinear ZNCC
        val v = 128.0 +
            45.0 * sin(2.0 * PI * x / 17.0) * cos(2.0 * PI * y / 19.0) +
            35.0 * cos(2.0 * PI * (x + y * 0.6) / 11.0) +
            20.0 * sin(2.0 * PI * x / 7.3 + 0.5)
        return v.toInt().coerceIn(0, 255)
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
        assertTrue(ref.pixels.all { it == argb(80, 80, 80) })
    }

    @Test
    fun `cumulative mask preserves temporary changes via logical OR and tracks earliest timestamp`() {
        val map = CumulativeChangeMap(10, 10)
        val maskFrame1 = ByteArray(100)
        maskFrame1[11] = 1
        maskFrame1[12] = 1

        val maskFrame2 = ByteArray(100)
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
    fun `cumulative map evaluatedPixelCount scopes percentage to ROI area`() {
        val map = CumulativeChangeMap(10, 10, evaluatedPixelCount = 25)
        val mask = ByteArray(100)
        mask[22] = 1
        mask[23] = 1
        mask[32] = 1
        mask[33] = 1
        mask[34] = 1 // 5 out of 25 ROI pixels = 20%
        map.accumulate(mask, timestampMs = 500L)
        assertEquals(5, map.cumulativeChangedPixels)
        assertEquals(25, map.denominatorPixels)
        assertEquals(20.0, map.cumulativePercentage, 1e-6)
    }

    @Test
    fun `region detector filters by minRegionSizePixels and respects bounds`() {
        val mask = ByteArray(20 * 20)
        for (y in 2..4) for (x in 3..5) mask[y * 20 + x] = 1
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
        val w = 96
        val h = 96
        fun pattern(x: Int, y: Int): Int {
            val bg = ((x * 2 + y * 3) % 90) + 30
            val block1 = if (x in 24..44 && y in 20..50) 190 else bg
            val block2 = if (x in 52..76 && y in 40..72) 230 else block1
            val diag = if (abs(x - y) < 4) 245 else block2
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

        val flatRef = solidBuffer(64, 64, 128, 128, 128)
        val flatComp = solidBuffer(64, 64, 135, 135, 135)
        val (_, failResult) = ImageAligner.alignComparisonToReference(flatRef, flatComp)
        assertTrue(failResult.attempted)
        assertFalse(failResult.success)
        assertTrue(failResult.diagnosticMessage.contains("failed", ignoreCase = true))
    }

    @Test
    fun `roi scoped comparison ignores outside changes and reports ROI area`() {
        val ref = solidBuffer(40, 40, 100, 100, 100)
        val comp = solidBuffer(40, 40, 100, 100, 100)
        // Change outside ROI (x=2, y=2)
        comp.pixels[2 * 40 + 2] = argb(255, 0, 0)
        // Change inside ROI (x=22, y=22) and (x=23, y=22)
        comp.pixels[22 * 40 + 22] = argb(200, 100, 100)
        comp.pixels[22 * 40 + 23] = argb(200, 100, 100)

        val roi = PixelBounds(left = 20, top = 20, right = 30, bottom = 30) // 10x10 = 100 px
        val result = PixelDiffEngine.compare(ref, comp, threshold = 25, activeRegions = listOf(roi))

        assertEquals(100, result.totalPixels)
        assertEquals(2, result.changedPixels)
        assertEquals(2.0, result.changedPercentage, 1e-6)
        assertEquals(0, result.binaryMask[2 * 40 + 2].toInt())
        assertEquals(1, result.binaryMask[22 * 40 + 22].toInt())
    }

    @Test
    fun `micro motion analyzer measures sub pixel displacement within 0_08 px`() {
        val w = 96
        val h = 96
        val refPx = IntArray(w * h) { idx ->
            val v = smoothTextureValue((idx % w).toFloat(), (idx / w).toFloat())
            argb(v, v, v)
        }
        // Sample comparison so feature appears shifted in sample coordinates by (+0.35, -0.20)
        val trueDx = 0.35f
        val trueDy = -0.20f
        val compPx = IntArray(w * h) { idx ->
            val sx = (idx % w) - trueDx
            val sy = (idx / w) - trueDy
            val v = smoothTextureValue(sx, sy)
            argb(v, v, v)
        }

        val roi = PixelBounds(left = 20, top = 20, right = 76, bottom = 76)
        val shift = MicroMotionAnalyzer.measureSubPixelShift(
            reference = PixelBuffer(w, h, refPx),
            comparison = PixelBuffer(w, h, compPx),
            roi = roi
        )

        assertTrue(shift.success)
        assertEquals(trueDx, shift.dx, 0.08f)
        assertEquals(trueDy, shift.dy, 0.08f)
    }

    @Test
    fun `dual joint ROI isolates piece-to-piece slip from shared camera vibration`() {
        val w = 120
        val h = 80
        val refPx = IntArray(w * h) { idx ->
            val v = smoothTextureValue((idx % w).toFloat(), (idx / w).toFloat())
            argb(v, v, v)
        }
        val ref = PixelBuffer(w, h, refPx)

        val settings = ComparisonSettings(
            regionMode = AnalysisRegionMode.DUAL_JOINT_ROI,
            primaryRoi = NormalizedRect(0.10f, 0.20f, 0.45f, 0.80f),
            secondaryRoi = NormalizedRect(0.55f, 0.20f, 0.90f, 0.80f),
            enableSubPixelTracking = true,
            microMotionThresholdPx = 0.25f
        )

        // Case 1: Both Zone A & Zone B experience identical camera vibration (+2.0f, -1.0f) -> zero joint slip
        val shakeDx = 2.0f
        val shakeDy = -1.0f
        val vibratedPx = IntArray(w * h) { idx ->
            val v = smoothTextureValue((idx % w) - shakeDx, (idx / w) - shakeDy)
            argb(v, v, v)
        }
        val vibratedStats = MicroMotionAnalyzer.analyze(ref, PixelBuffer(w, h, vibratedPx), settings)
        assertNotNull(vibratedStats)
        assertFalse(vibratedStats!!.microMovementDetected)
        assertNotNull(vibratedStats.relativeMagnitudePx)
        assertTrue(vibratedStats.relativeMagnitudePx!! < 0.15f)

        // Case 2: Same camera vibration (+2.0, -1.0), PLUS Piece B slips +0.45 px horizontally past Piece A
        val jointSlipDx = 0.45f
        val slippedPx = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val dx = if (x >= w / 2) shakeDx + jointSlipDx else shakeDx
            val v = smoothTextureValue(x - dx, y - shakeDy)
            argb(v, v, v)
        }
        val slipStats = MicroMotionAnalyzer.analyze(ref, PixelBuffer(w, h, slippedPx), settings)
        assertNotNull(slipStats)
        assertTrue(slipStats!!.microMovementDetected)
        assertEquals(jointSlipDx, slipStats.relativeShiftDx ?: 0f, 0.10f)
        assertTrue((slipStats.relativeMagnitudePx ?: 0f) >= 0.35f)
    }

    @Test
    fun `ellipse and freehand rope polygon masks isolate pixel diff strictly inside drawn shape`() {
        val w = 100
        val h = 100
        val ref = solidBuffer(w, h, 80, 80, 80)
        val comp = solidBuffer(w, h, 80, 80, 80)

        // Corner pixel inside bounding box [20..80]x[20..80] yet OUTSIDE centered circle/ellipse
        comp.pixels[21 * w + 21] = argb(255, 0, 0)
        // Center pixel INSIDE circle/ellipse
        comp.pixels[50 * w + 50] = argb(255, 0, 0)

        val circleRoi = NormalizedRect(0.20f, 0.20f, 0.80f, 0.80f, RoiShapeType.ELLIPSE)
        val circleMask = RoiMaskHelper.buildMaskForRect(circleRoi, w, h)
        val circleDiff = PixelDiffEngine.compare(ref, comp, threshold = 25, roiMask = circleMask)

        assertEquals(1, circleDiff.changedPixels)
        assertEquals(0, circleDiff.binaryMask[21 * w + 21].toInt())
        assertEquals(1, circleDiff.binaryMask[50 * w + 50].toInt())
        assertTrue(circleDiff.totalPixels < (60 * 60))

        // Triangle freehand rope in top-left quadrant: vertices (0.10,0.10), (0.50,0.10), (0.10,0.50)
        val ropeRoi = NormalizedRect.fromPolygon(
            listOf(
                NormalizedPoint(0.10f, 0.10f),
                NormalizedPoint(0.50f, 0.10f),
                NormalizedPoint(0.10f, 0.50f)
            )
        )
        val ropeComp = solidBuffer(w, h, 80, 80, 80)
        ropeComp.pixels[18 * w + 18] = argb(255, 0, 0) // inside triangle
        ropeComp.pixels[45 * w + 45] = argb(255, 0, 0) // inside bounding box, outside triangle hypotenuse
        val ropeMask = RoiMaskHelper.buildMaskForRect(ropeRoi, w, h)
        val ropeDiff = PixelDiffEngine.compare(ref, ropeComp, threshold = 25, roiMask = ropeMask)

        assertEquals(1, ropeDiff.changedPixels)
        assertEquals(1, ropeDiff.binaryMask[18 * w + 18].toInt())
        assertEquals(0, ropeDiff.binaryMask[45 * w + 45].toInt())
    }

    @Test
    fun `freehand rope dual joint ignores noisy distraction outside polygon rope`() {
        val w = 120
        val h = 80
        val refPx = IntArray(w * h) { idx ->
            val v = smoothTextureValue((idx % w).toFloat(), (idx / w).toFloat())
            argb(v, v, v)
        }
        val ref = PixelBuffer(w, h, refPx)

        // Polygon A covers left diamond; Polygon B covers right diamond; corner distraction outside diamond
        val polyA = NormalizedRect.fromPolygon(
            listOf(
                NormalizedPoint(0.25f, 0.15f),
                NormalizedPoint(0.45f, 0.50f),
                NormalizedPoint(0.25f, 0.85f),
                NormalizedPoint(0.05f, 0.50f)
            )
        )
        val polyB = NormalizedRect.fromPolygon(
            listOf(
                NormalizedPoint(0.75f, 0.15f),
                NormalizedPoint(0.95f, 0.50f),
                NormalizedPoint(0.75f, 0.85f),
                NormalizedPoint(0.55f, 0.50f)
            )
        )
        val slip = 0.40f
        val compPx = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val dx = if (x >= w / 2) slip else 0f
            val v = smoothTextureValue(x - dx, y.toFloat())
            argb(v, v, v)
        }
        val settings = ComparisonSettings(
            regionMode = AnalysisRegionMode.DUAL_JOINT_ROI,
            primaryRoi = polyA,
            secondaryRoi = polyB,
            enableSubPixelTracking = true,
            microMotionThresholdPx = 0.25f
        )
        val stats = MicroMotionAnalyzer.analyze(ref, PixelBuffer(w, h, compPx), settings)
        assertNotNull(stats)
        assertTrue(stats!!.microMovementDetected)
        assertEquals(slip, stats.relativeShiftDx ?: 0f, 0.10f)
    }

    @Test
    fun `pipeline integrates normalization and diff accurately`() {
        val ref = solidBuffer(40, 30, 100, 100, 100)
        val comp = solidBuffer(80, 60, 100, 100, 100)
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

    @Test
    fun `diff-only isolation blacks out background and honors adjustable buffer around changed pixels`() {
        val w = 25
        val h = 25
        val ref = solidBuffer(w, h, 100, 120, 140)
        val comp = solidBuffer(w, h, 100, 120, 140)
        // Single changed pixel at center (12, 12)
        val cx = 12
        val cy = 12
        comp.pixels[cy * w + cx] = argb(255, 40, 40)

        val diff = PixelDiffEngine.compare(ref, comp, threshold = 25)
        assertEquals(1, diff.changedPixels)

        // With buffer = 0: ONLY (12, 12) is visible
        val mask0 = PixelDiffEngine.buildBufferedMask(diff.binaryMask, w, h, bufferPx = 0)
        assertTrue(mask0[cy * w + cx])
        assertFalse(mask0[cy * w + (cx + 1)])

        // With buffer = 2: orthogonal neighbor (14, 12) is inside buffer, far corner (0, 0) & diagonal 2px (14, 14) are outside
        val mask2 = PixelDiffEngine.buildBufferedMask(diff.binaryMask, w, h, bufferPx = 2)
        assertTrue(mask2[cy * w + cx])
        assertTrue(mask2[cy * w + (cx + 2)])
        assertTrue(mask2[(cy + 1) * w + (cx + 1)]) // diagonal 1px (~1.41 <= 2)
        assertFalse(mask2[(cy + 2) * w + (cx + 2)]) // diagonal 2px (~2.83 > 2)
        assertFalse(mask2[0])

        val isolatedOverlay = PixelDiffEngine.renderColorOverlayPixels(
            comparisonPixels = comp.pixels,
            rawDiffValues = diff.rawDiffValues,
            binaryMask = diff.binaryMask,
            gainMultiplier = 1,
            width = w,
            height = h,
            isolateDiffOnly = true,
            bufferPx = 2
        )
        assertEquals(0xFF000000.toInt(), isolatedOverlay[0])
        assertTrue(isolatedOverlay[cy * w + (cx + 2)] != 0xFF000000.toInt())
        assertTrue(isolatedOverlay[cy * w + cx] != 0xFF000000.toInt())

        val isolatedComp = PixelDiffEngine.renderComparisonIsolatedPixels(
            comparisonPixels = comp.pixels,
            binaryMask = diff.binaryMask,
            width = w,
            height = h,
            isolateDiffOnly = true,
            bufferPx = 2
        )
        assertEquals(0xFF000000.toInt(), isolatedComp[0])
        assertEquals(comp.pixels[cy * w + (cx + 2)], isolatedComp[cy * w + (cx + 2)])

        val cumMap = CumulativeChangeMap(w, h)
        cumMap.accumulate(diff.binaryMask, 1000L)
        val cumIsolated = cumMap.renderCumulativeOverlayPixels(
            referencePixels = ref.pixels,
            maxTimestampMs = 1000L,
            isolateDiffOnly = true,
            bufferPx = 2
        )
        assertEquals(0xFF000000.toInt(), cumIsolated[0])
        assertTrue(cumIsolated[cy * w + (cx + 2)] != 0xFF000000.toInt())
    }
}
