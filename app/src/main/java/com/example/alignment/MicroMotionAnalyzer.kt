package com.example.alignment

import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.ComparisonSettings
import com.example.domain.model.MicroMotionStats
import com.example.domain.model.PixelBounds
import com.example.domain.model.RoiShapeType
import com.example.domain.model.SubPixelShift
import com.example.processing.PixelBuffer
import com.example.processing.RoiMaskHelper
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Sub-pixel ROI micro-movement detector using coarse-to-fine bilinearly interpolated ZNCC.
 *
 * Supports:
 * - Single ROI mode: measures sub-pixel displacement (dx, dy) inside a selected region.
 * - Dual Joint ROI mode (e.g. butt joint Piece A vs Piece B): measures Zone A and Zone B
 *   independently and computes relative joint movement (dxB - dxA, dyB - dyA), isolating
 *   piece-to-piece slip from shared camera vibration.
 */
object MicroMotionAnalyzer {

    private const val MIN_CONFIDENCE = 0.40f
    private const val MIN_VARIANCE = 4.0

    fun analyze(
        reference: PixelBuffer,
        comparison: PixelBuffer,
        settings: ComparisonSettings
    ): MicroMotionStats? {
        if (settings.regionMode == AnalysisRegionMode.FULL_FRAME || !settings.enableSubPixelTracking) {
            return null
        }

        val w = reference.width
        val h = reference.height
        val primaryBounds = settings.primaryRoi.toPixelBounds(w, h)
        val primaryMask = if (settings.primaryRoi.shapeType != RoiShapeType.RECTANGLE) {
            RoiMaskHelper.buildMaskForRect(settings.primaryRoi, w, h)
        } else null
        val primaryShift = measureSubPixelShift(reference, comparison, primaryBounds, roiMask = primaryMask)

        return if (settings.regionMode == AnalysisRegionMode.DUAL_JOINT_ROI) {
            val secondaryBounds = settings.secondaryRoi.toPixelBounds(w, h)
            val secondaryMask = if (settings.secondaryRoi.shapeType != RoiShapeType.RECTANGLE) {
                RoiMaskHelper.buildMaskForRect(settings.secondaryRoi, w, h)
            } else null
            val secondaryShift = measureSubPixelShift(reference, comparison, secondaryBounds, roiMask = secondaryMask)

            if (primaryShift.success && secondaryShift.success) {
                val relDx = secondaryShift.dx - primaryShift.dx
                val relDy = secondaryShift.dy - primaryShift.dy
                val relMag = hypot(relDx.toDouble(), relDy.toDouble()).toFloat()
                MicroMotionStats(
                    regionMode = AnalysisRegionMode.DUAL_JOINT_ROI,
                    primaryShift = primaryShift,
                    secondaryShift = secondaryShift,
                    relativeShiftDx = relDx,
                    relativeShiftDy = relDy,
                    relativeMagnitudePx = relMag,
                    microMovementDetected = relMag >= settings.microMotionThresholdPx
                )
            } else {
                MicroMotionStats(
                    regionMode = AnalysisRegionMode.DUAL_JOINT_ROI,
                    primaryShift = primaryShift,
                    secondaryShift = secondaryShift,
                    relativeShiftDx = null,
                    relativeShiftDy = null,
                    relativeMagnitudePx = null,
                    microMovementDetected = false
                )
            }
        } else {
            MicroMotionStats(
                regionMode = AnalysisRegionMode.SINGLE_ROI,
                primaryShift = primaryShift,
                microMovementDetected = primaryShift.success &&
                    primaryShift.magnitudePx >= settings.microMotionThresholdPx
            )
        }
    }

    fun measureSubPixelShift(
        reference: PixelBuffer,
        comparison: PixelBuffer,
        roi: PixelBounds,
        maxSearchPx: Int = 10,
        roiMask: BooleanArray? = null
    ): SubPixelShift {
        val w = reference.width
        val h = reference.height
        val boundedMax = minOf(maxSearchPx, roi.width / 2, roi.height / 2).coerceAtLeast(2)

        if (roi.width < 6 || roi.height < 6) {
            return SubPixelShift(
                success = false,
                diagnostic = "Region too small (${roi.width}x${roi.height}) for sub-pixel tracking."
            )
        }

        val refPx = reference.pixels
        val compPx = comparison.pixels

        val stride = (maxOf(roi.width, roi.height) / 64).coerceAtLeast(1)
        val variance = estimateRoiVariance(refPx, w, roi, stride, roiMask)
        if (variance < MIN_VARIANCE) {
            return SubPixelShift(
                success = false,
                confidence = 0f,
                diagnostic = "Region lacks texture or edge detail for motion tracking."
            )
        }

        // 1. Coarse integer search (step 2 when search >= 6)
        val coarseStep = if (boundedMax >= 6) 2 else 1
        var bestDx = 0
        var bestDy = 0
        var bestCorr = Float.NEGATIVE_INFINITY

        var dy = -boundedMax
        while (dy <= boundedMax) {
            var dx = -boundedMax
            while (dx <= boundedMax) {
                val c = computeRoiZnccInt(refPx, compPx, w, h, roi, stride, dx, dy, roiMask)
                val distSq = dx * dx + dy * dy
                val bestDistSq = bestDx * bestDx + bestDy * bestDy
                if (c > bestCorr + 0.001f || (abs(c - bestCorr) <= 0.001f && distSq < bestDistSq)) {
                    bestCorr = c
                    bestDx = dx
                    bestDy = dy
                }
                dx += coarseStep
            }
            dy += coarseStep
        }

        // 2. Fine integer search around coarse peak (stride 1 for high precision)
        val fineStride = (maxOf(roi.width, roi.height) / 96).coerceAtLeast(1)
        var intDx = bestDx
        var intDy = bestDy
        var intCorr = Float.NEGATIVE_INFINITY
        for (ry in (bestDy - coarseStep)..(bestDy + coarseStep)) {
            if (ry < -boundedMax || ry > boundedMax) continue
            for (rx in (bestDx - coarseStep)..(bestDx + coarseStep)) {
                if (rx < -boundedMax || rx > boundedMax) continue
                val c = computeRoiZnccInt(refPx, compPx, w, h, roi, fineStride, rx, ry, roiMask)
                val distSq = rx * rx + ry * ry
                val bestDistSq = intDx * intDx + intDy * intDy
                if (c > intCorr + 0.001f || (abs(c - intCorr) <= 0.001f && distSq < bestDistSq)) {
                    intCorr = c
                    intDx = rx
                    intDy = ry
                }
            }
        }

        if (intCorr.isNaN() || intCorr < MIN_CONFIDENCE) {
            return SubPixelShift(
                success = false,
                confidence = intCorr.coerceIn(0f, 1f),
                diagnostic = "Low match confidence (${(intCorr.coerceIn(0f, 1f) * 100).toInt()}%) in region."
            )
        }

        // 3. Multi-stage continuous bilinear-interpolated ZNCC refinement down to ~0.02 px
        var subDx = intDx.toFloat()
        var subDy = intDy.toFloat()
        var subCorr = intCorr

        val stages = floatArrayOf(0.25f, 0.05f, 0.015f)
        for (step in stages) {
            val centerDx = subDx
            val centerDy = subDy
            for (iy in -3..3) {
                val candDy = centerDy + iy * step
                if (abs(candDy) > boundedMax) continue
                for (ix in -3..3) {
                    val candDx = centerDx + ix * step
                    if (abs(candDx) > boundedMax) continue
                    val c = computeRoiZnccSubPixel(refPx, compPx, w, h, roi, fineStride, candDx, candDy, roiMask)
                    if (c > subCorr + 1e-6f) {
                        subCorr = c
                        subDx = candDx
                        subDy = candDy
                    }
                }
            }
        }

        val mag = hypot(subDx.toDouble(), subDy.toDouble()).toFloat()
        return SubPixelShift(
            dx = subDx,
            dy = subDy,
            magnitudePx = mag,
            confidence = subCorr.coerceIn(0f, 1f),
            success = true,
            diagnostic = String.format(
                java.util.Locale.US,
                "Δ(%.2f, %.2f) px • %.2f px (%d%% match)",
                subDx, subDy, mag, (subCorr * 100).toInt()
            )
        )
    }

    private fun estimateRoiVariance(
        pixels: IntArray,
        w: Int,
        roi: PixelBounds,
        stride: Int,
        roiMask: BooleanArray?
    ): Double {
        var sum = 0.0
        var sumSq = 0.0
        var n = 0
        var y = roi.top
        while (y < roi.bottom) {
            val row = y * w
            var x = roi.left
            while (x < roi.right) {
                val idx = row + x
                if (roiMask == null || roiMask[idx]) {
                    val l = luma(pixels[idx]).toDouble()
                    sum += l
                    sumSq += l * l
                    n++
                }
                x += stride
            }
            y += stride
        }
        if (n <= 1) return 0.0
        val mean = sum / n
        return (sumSq / n) - (mean * mean)
    }

    private fun computeRoiZnccInt(
        refPx: IntArray,
        compPx: IntArray,
        w: Int,
        h: Int,
        roi: PixelBounds,
        stride: Int,
        dx: Int,
        dy: Int,
        roiMask: BooleanArray?
    ): Float {
        var sumA = 0.0
        var sumB = 0.0
        var sumAA = 0.0
        var sumBB = 0.0
        var sumAB = 0.0
        var n = 0

        var y = roi.top
        while (y < roi.bottom) {
            val sy = y + dy
            if (sy in 0 until h) {
                val rowA = y * w
                val rowB = sy * w
                var x = roi.left
                while (x < roi.right) {
                    val idxA = rowA + x
                    val sx = x + dx
                    if (sx in 0 until w && (roiMask == null || roiMask[idxA])) {
                        val a = luma(refPx[idxA]).toDouble()
                        val b = luma(compPx[rowB + sx]).toDouble()
                        sumA += a
                        sumB += b
                        sumAA += a * a
                        sumBB += b * b
                        sumAB += a * b
                        n++
                    }
                    x += stride
                }
            }
            y += stride
        }
        return finalizeZncc(sumA, sumB, sumAA, sumBB, sumAB, n)
    }

    private fun computeRoiZnccSubPixel(
        refPx: IntArray,
        compPx: IntArray,
        w: Int,
        h: Int,
        roi: PixelBounds,
        stride: Int,
        dx: Float,
        dy: Float,
        roiMask: BooleanArray?
    ): Float {
        var sumA = 0.0
        var sumB = 0.0
        var sumAA = 0.0
        var sumBB = 0.0
        var sumAB = 0.0
        var n = 0

        val maxX = (w - 2).coerceAtLeast(0)
        val maxY = (h - 2).coerceAtLeast(0)

        var y = roi.top
        while (y < roi.bottom) {
            val fy = y + dy
            val y0 = floor(fy).toInt()
            if (y0 in 0..maxY) {
                val wy = (fy - y0).toDouble()
                val invWy = 1.0 - wy
                val rowA = y * w
                val rowB0 = y0 * w
                val rowB1 = (y0 + 1).coerceAtMost(h - 1) * w

                var x = roi.left
                while (x < roi.right) {
                    val idxA = rowA + x
                    val fx = x + dx
                    val x0 = floor(fx).toInt()
                    if (x0 in 0..maxX && (roiMask == null || roiMask[idxA])) {
                        val wx = (fx - x0).toDouble()
                        val invWx = 1.0 - wx
                        val x1 = (x0 + 1).coerceAtMost(w - 1)

                        val a = luma(refPx[idxA]).toDouble()
                        val l00 = luma(compPx[rowB0 + x0]).toDouble()
                        val l10 = luma(compPx[rowB0 + x1]).toDouble()
                        val l01 = luma(compPx[rowB1 + x0]).toDouble()
                        val l11 = luma(compPx[rowB1 + x1]).toDouble()

                        val b = (l00 * invWx + l10 * wx) * invWy + (l01 * invWx + l11 * wx) * wy
                        sumA += a
                        sumB += b
                        sumAA += a * a
                        sumBB += b * b
                        sumAB += a * b
                        n++
                    }
                    x += stride
                }
            }
            y += stride
        }
        return finalizeZncc(sumA, sumB, sumAA, sumBB, sumAB, n)
    }

    private fun finalizeZncc(
        sumA: Double,
        sumB: Double,
        sumAA: Double,
        sumBB: Double,
        sumAB: Double,
        n: Int
    ): Float {
        if (n <= 4) return 0f
        val meanA = sumA / n
        val meanB = sumB / n
        val varA = (sumAA / n) - (meanA * meanA)
        val varB = (sumBB / n) - (meanB * meanB)
        val denom = sqrt(varA.coerceAtLeast(0.0) * varB.coerceAtLeast(0.0))
        if (denom < 1e-3) return 0f
        val cov = (sumAB / n) - (meanA * meanB)
        return (cov / denom).toFloat()
    }

    private fun luma(argb: Int): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return (77 * r + 150 * g + 29 * b) ushr 8
    }
}
