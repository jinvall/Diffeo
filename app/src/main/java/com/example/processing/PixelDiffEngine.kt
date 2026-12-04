package com.example.processing

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure Kotlin ARGB pixel buffer for deterministic CPU processing and JVM unit testing.
 */
class PixelBuffer(
    val width: Int,
    val height: Int,
    val pixels: IntArray = IntArray(width * height)
) {
    init {
        require(width > 0 && height > 0) { "PixelBuffer dimensions must be positive: ${width}x$height" }
        require(pixels.size == width * height) {
            "Pixel array size (${pixels.size}) must equal width*height (${width * height})"
        }
    }

    val totalPixels: Int get() = width * height

    fun toBitmap(): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        return bitmap
    }

    companion object {
        fun fromBitmap(bitmap: Bitmap): PixelBuffer {
            val argbBitmap = if (bitmap.config == Bitmap.Config.ARGB_8888) {
                bitmap
            } else {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)
            }
            val w = argbBitmap.width
            val h = argbBitmap.height
            val buffer = IntArray(w * h)
            argbBitmap.getPixels(buffer, 0, w, 0, 0, w, h)
            if (argbBitmap !== bitmap) {
                argbBitmap.recycle()
            }
            return PixelBuffer(w, h, buffer)
        }
    }
}

data class PixelDiffResult(
    val width: Int,
    val height: Int,
    val rawDiffValues: ByteArray,
    val binaryMask: ByteArray,
    val changedPixels: Int,
    val totalPixels: Int,
    val changedPercentage: Double,
    val averageDifference: Double,
    val maxDifference: Int
)

/**
 * Core Pixel Comparison Engine.
 *
 * Implements:
 *   D(x, y) = max(|R1 - R2|, |G1 - G2|, |B1 - B2|)
 *   Changed iff D(x, y) > threshold
 */
object PixelDiffEngine {

    fun compare(
        reference: PixelBuffer,
        comparison: PixelBuffer,
        threshold: Int,
        reuseRawDiff: ByteArray? = null,
        reuseBinaryMask: ByteArray? = null
    ): PixelDiffResult {
        require(reference.width == comparison.width && reference.height == comparison.height) {
            "Buffers must share dimensions (${reference.width}x${reference.height} vs ${comparison.width}x${comparison.height})"
        }
        val clampedThreshold = threshold.coerceIn(0, 255)
        val total = reference.totalPixels
        val refPixels = reference.pixels
        val compPixels = comparison.pixels

        val rawDiff = if (reuseRawDiff != null && reuseRawDiff.size == total) {
            reuseRawDiff
        } else {
            ByteArray(total)
        }
        val mask = if (reuseBinaryMask != null && reuseBinaryMask.size == total) {
            reuseBinaryMask
        } else {
            ByteArray(total)
        }

        var changedCount = 0
        var sumDiff = 0L
        var maxDiff = 0

        for (i in 0 until total) {
            val p1 = refPixels[i]
            val p2 = compPixels[i]

            val r1 = (p1 ushr 16) and 0xFF
            val g1 = (p1 ushr 8) and 0xFF
            val b1 = p1 and 0xFF

            val r2 = (p2 ushr 16) and 0xFF
            val g2 = (p2 ushr 8) and 0xFF
            val b2 = p2 and 0xFF

            val dR = abs(r1 - r2)
            val dG = abs(g1 - g2)
            val dB = abs(b1 - b2)
            val d = max(dR, max(dG, dB))

            rawDiff[i] = d.toByte()
            sumDiff += d
            if (d > maxDiff) maxDiff = d

            if (d > clampedThreshold) {
                mask[i] = 1
                changedCount++
            } else {
                mask[i] = 0
            }
        }

        val pct = if (total > 0) (changedCount.toDouble() / total.toDouble()) * 100.0 else 0.0
        val avg = if (total > 0) sumDiff.toDouble() / total.toDouble() else 0.0

        return PixelDiffResult(
            width = reference.width,
            height = reference.height,
            rawDiffValues = rawDiff,
            binaryMask = mask,
            changedPixels = changedCount,
            totalPixels = total,
            changedPercentage = pct,
            averageDifference = avg,
            maxDifference = maxDiff
        )
    }

    fun renderAbsoluteDiffPixels(
        rawDiffValues: ByteArray,
        outPixels: IntArray = IntArray(rawDiffValues.size)
    ): IntArray {
        for (i in rawDiffValues.indices) {
            val d = rawDiffValues[i].toInt() and 0xFF
            outPixels[i] = (0xFF shl 24) or (d shl 16) or (d shl 8) or d
        }
        return outPixels
    }

    fun renderBinaryMaskPixels(
        binaryMask: ByteArray,
        outPixels: IntArray = IntArray(binaryMask.size)
    ): IntArray {
        for (i in binaryMask.indices) {
            outPixels[i] = if (binaryMask[i].toInt() != 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }
        return outPixels
    }

    fun renderColorOverlayPixels(
        comparisonPixels: IntArray,
        rawDiffValues: ByteArray,
        binaryMask: ByteArray,
        outPixels: IntArray = IntArray(comparisonPixels.size)
    ): IntArray {
        for (i in comparisonPixels.indices) {
            val base = comparisonPixels[i]
            val r = (base ushr 16) and 0xFF
            val g = (base ushr 8) and 0xFF
            val b = base and 0xFF

            if (binaryMask[i].toInt() == 0) {
                // Slightly dim unchanged background pixels so changed regions pop clearly
                val dr = (r * 0.55f).roundToInt()
                val dg = (g * 0.55f).roundToInt()
                val db = (b * 0.55f).roundToInt()
                outPixels[i] = (0xFF shl 24) or (dr shl 16) or (dg shl 8) or db
            } else {
                val d = rawDiffValues[i].toInt() and 0xFF
                val norm = (d / 255f).coerceIn(0f, 1f)
                // Heat ramp: Cyan (#00E5FF) -> Amber (#FFB300) -> Coral Magenta (#FF1744)
                val hr: Int
                val hg: Int
                val hb: Int
                if (norm < 0.5f) {
                    val t = norm * 2f
                    hr = (0 + (255 - 0) * t).roundToInt()
                    hg = (229 + (179 - 229) * t).roundToInt()
                    hb = (255 + (0 - 255) * t).roundToInt()
                } else {
                    val t = (norm - 0.5f) * 2f
                    hr = 255
                    hg = (179 + (23 - 179) * t).roundToInt()
                    hb = (0 + (68 - 0) * t).roundToInt()
                }
                val alpha = 0.78f
                val inv = 1f - alpha
                val outR = (r * inv + hr * alpha).roundToInt().coerceIn(0, 255)
                val outG = (g * inv + hg * alpha).roundToInt().coerceIn(0, 255)
                val outB = (b * inv + hb * alpha).roundToInt().coerceIn(0, 255)
                outPixels[i] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
        return outPixels
    }
}
