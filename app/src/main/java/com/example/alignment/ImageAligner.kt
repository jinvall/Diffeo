package com.example.alignment

import com.example.domain.model.AlignmentResult
import com.example.processing.PixelBuffer
import kotlin.math.sqrt

/**
 * CPU-only coarse-to-fine 2D translational image registration using Zero-Mean Normalized
 * Cross-Correlation (ZNCC) on luminance.
 *
 * - Never modifies the reference image.
 * - Reports explicit diagnostics and failure states when correlation is too low or the scene lacks structure.
 */
object ImageAligner {

    private const val MAX_SHIFT_PX = 20
    private const val MIN_CONFIDENCE_THRESHOLD = 0.35f

    fun alignComparisonToReference(
        reference: PixelBuffer,
        comparison: PixelBuffer,
        maxShiftPx: Int = MAX_SHIFT_PX,
        reusePixels: IntArray? = null
    ): Pair<PixelBuffer, AlignmentResult> {
        require(reference.width == comparison.width && reference.height == comparison.height)

        val w = reference.width
        val h = reference.height
        val refPx = reference.pixels
        val compPx = comparison.pixels

        // Subsample stride so search operates on ~120px-160px grid regardless of 4K/1080p input
        val stride = (maxOf(w, h) / 140).coerceAtLeast(1)
        val margin = (maxShiftPx + 2).coerceAtMost(minOf(w, h) / 4)

        if (w <= margin * 2 + 4 || h <= margin * 2 + 4) {
            return comparison to AlignmentResult(
                attempted = true,
                success = false,
                diagnosticMessage = "Alignment skipped: frame dimensions (${w}x$h) too small for search window."
            )
        }

        // Check reference luminance variance first
        val refVariance = estimateVariance(refPx, w, h, margin, stride)
        if (refVariance < 4.0) {
            return comparison to AlignmentResult(
                attempted = true,
                success = false,
                confidence = 0f,
                diagnosticMessage = "Alignment failed: reference frame lacks texture or edge contrast."
            )
        }

        // Coarse search at step = max(1, maxShiftPx / 10)
        val coarseStep = if (maxShiftPx >= 8) 2 else 1
        var bestDx = 0
        var bestDy = 0
        var bestCorr = Float.NEGATIVE_INFINITY

        var dy = -maxShiftPx
        while (dy <= maxShiftPx) {
            var dx = -maxShiftPx
            while (dx <= maxShiftPx) {
                val corr = computeZncc(refPx, compPx, w, h, margin, stride, dx, dy)
                val distSq = dx * dx + dy * dy
                val bestDistSq = bestDx * bestDx + bestDy * bestDy
                if (corr > bestCorr + 0.001f || (kotlin.math.abs(corr - bestCorr) <= 0.001f && distSq < bestDistSq)) {
                    bestCorr = corr
                    bestDx = dx
                    bestDy = dy
                }
                dx += coarseStep
            }
            dy += coarseStep
        }

        // Fine local refinement around (bestDx, bestDy) with stride = max(1, stride / 2)
        val fineStride = (stride / 2).coerceAtLeast(1)
        var fineBestDx = bestDx
        var fineBestDy = bestDy
        var fineBestCorr = Float.NEGATIVE_INFINITY

        for (ry in (bestDy - coarseStep)..(bestDy + coarseStep)) {
            if (ry < -maxShiftPx || ry > maxShiftPx) continue
            for (rx in (bestDx - coarseStep)..(bestDx + coarseStep)) {
                if (rx < -maxShiftPx || rx > maxShiftPx) continue
                val corr = computeZncc(refPx, compPx, w, h, margin, fineStride, rx, ry)
                val distSq = rx * rx + ry * ry
                val bestDistSq = fineBestDx * fineBestDx + fineBestDy * fineBestDy
                if (corr > fineBestCorr + 0.001f || (kotlin.math.abs(corr - fineBestCorr) <= 0.001f && distSq < bestDistSq)) {
                    fineBestCorr = corr
                    fineBestDx = rx
                    fineBestDy = ry
                }
            }
        }

        if (fineBestCorr.isNaN() || fineBestCorr < MIN_CONFIDENCE_THRESHOLD) {
            return comparison to AlignmentResult(
                attempted = true,
                success = false,
                dx = 0,
                dy = 0,
                confidence = fineBestCorr.coerceIn(0f, 1f),
                diagnosticMessage = "Alignment failed: correlation too low (${(fineBestCorr.coerceIn(0f, 1f) * 100).toInt()}%); original frame preserved."
            )
        }

        if (fineBestDx == 0 && fineBestDy == 0) {
            return comparison to AlignmentResult(
                attempted = true,
                success = true,
                dx = 0,
                dy = 0,
                confidence = fineBestCorr.coerceIn(0f, 1f),
                diagnosticMessage = "Aligned (0px offset, ${(fineBestCorr * 100).toInt()}% confidence)"
            )
        }

        // Shift comparison by (+fineBestDx, +fineBestDy) sampling so comparison[y + dy, x + dx] aligns onto reference[y, x]
        val out = if (reusePixels != null && reusePixels.size == w * h) {
            reusePixels
        } else {
            IntArray(w * h)
        }

        for (y in 0 until h) {
            val sy = (y + fineBestDy).coerceIn(0, h - 1)
            val dstRow = y * w
            val srcRow = sy * w
            for (x in 0 until w) {
                val sx = (x + fineBestDx).coerceIn(0, w - 1)
                out[dstRow + x] = compPx[srcRow + sx]
            }
        }

        return PixelBuffer(w, h, out) to AlignmentResult(
            attempted = true,
            success = true,
            dx = fineBestDx,
            dy = fineBestDy,
            confidence = fineBestCorr.coerceIn(0f, 1f),
            diagnosticMessage = "Aligned shift (${fineBestDx}px, ${fineBestDy}px) at ${(fineBestCorr * 100).toInt()}% confidence"
        )
    }

    private fun estimateVariance(pixels: IntArray, w: Int, h: Int, margin: Int, stride: Int): Double {
        var sum = 0.0
        var sumSq = 0.0
        var n = 0
        var y = margin
        while (y < h - margin) {
            var x = margin
            val row = y * w
            while (x < w - margin) {
                val luma = luma(pixels[row + x]).toDouble()
                sum += luma
                sumSq += luma * luma
                n++
                x += stride
            }
            y += stride
        }
        if (n <= 1) return 0.0
        val mean = sum / n
        return (sumSq / n) - (mean * mean)
    }

    private fun computeZncc(
        refPx: IntArray,
        compPx: IntArray,
        w: Int,
        h: Int,
        margin: Int,
        stride: Int,
        dx: Int,
        dy: Int
    ): Float {
        var sumA = 0.0
        var sumB = 0.0
        var sumAA = 0.0
        var sumBB = 0.0
        var sumAB = 0.0
        var n = 0

        var y = margin
        while (y < h - margin) {
            val rowA = y * w
            val rowB = (y + dy) * w
            var x = margin
            while (x < w - margin) {
                val a = luma(refPx[rowA + x]).toDouble()
                val b = luma(compPx[rowB + (x + dx)]).toDouble()
                sumA += a
                sumB += b
                sumAA += a * a
                sumBB += b * b
                sumAB += a * b
                n++
                x += stride
            }
            y += stride
        }

        if (n <= 1) return 0f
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
