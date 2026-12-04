package com.example.processing

import kotlin.math.roundToInt

/**
 * Optional conservative brightness normalization.
 *
 * Uses a subsampled median luminance ratio so small/moderate localized object changes
 * are NOT washed out while global exposure shifts between two recordings are compensated.
 */
object BrightnessNormalizer {

    fun normalizeBrightness(
        reference: PixelBuffer,
        comparison: PixelBuffer,
        reusePixels: IntArray? = null
    ): PixelBuffer {
        require(reference.width == comparison.width && reference.height == comparison.height)
        val total = reference.totalPixels
        val refPx = reference.pixels
        val compPx = comparison.pixels

        // Sample up to ~4096 pixels uniformly across the frame for fast, robust median luminance
        val step = (total / 4096).coerceAtLeast(1)
        val refLumaHist = IntArray(256)
        val compLumaHist = IntArray(256)
        var sampleCount = 0

        var i = 0
        while (i < total) {
            val p1 = refPx[i]
            val p2 = compPx[i]
            val y1 = ((77 * ((p1 ushr 16) and 0xFF) + 150 * ((p1 ushr 8) and 0xFF) + 29 * (p1 and 0xFF)) ushr 8).coerceIn(0, 255)
            val y2 = ((77 * ((p2 ushr 16) and 0xFF) + 150 * ((p2 ushr 8) and 0xFF) + 29 * (p2 and 0xFF)) ushr 8).coerceIn(0, 255)
            refLumaHist[y1]++
            compLumaHist[y2]++
            sampleCount++
            i += step
        }

        val refMedian = histogramMedian(refLumaHist, sampleCount).coerceAtLeast(8)
        val compMedian = histogramMedian(compLumaHist, sampleCount).coerceAtLeast(8)

        // Clamp gain so extreme dark/bright frames don't amplify sensor noise uncontrollably
        val gain = (refMedian.toFloat() / compMedian.toFloat()).coerceIn(0.65f, 1.55f)
        if (kotlin.math.abs(gain - 1f) < 0.015f) {
            return comparison
        }

        val out = if (reusePixels != null && reusePixels.size == total) {
            reusePixels
        } else {
            IntArray(total)
        }

        for (idx in 0 until total) {
            val p = compPx[idx]
            val r = (((p ushr 16) and 0xFF) * gain).roundToInt().coerceIn(0, 255)
            val g = (((p ushr 8) and 0xFF) * gain).roundToInt().coerceIn(0, 255)
            val b = ((p and 0xFF) * gain).roundToInt().coerceIn(0, 255)
            out[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        return PixelBuffer(comparison.width, comparison.height, out)
    }

    private fun histogramMedian(hist: IntArray, count: Int): Int {
        val target = count / 2
        var acc = 0
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= target) return v
        }
        return 128
    }
}
