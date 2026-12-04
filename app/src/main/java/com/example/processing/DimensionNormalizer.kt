package com.example.processing

import kotlin.math.roundToInt

/**
 * Normalizes comparison frame dimensions to match the reference frame dimensions
 * using deterministic bilinear interpolation on ARGB pixels without mutating the reference image.
 */
object DimensionNormalizer {

    fun normalizeToMatch(
        source: PixelBuffer,
        targetWidth: Int,
        targetHeight: Int,
        reusePixels: IntArray? = null
    ): PixelBuffer {
        if (source.width == targetWidth && source.height == targetHeight) {
            return source
        }
        val outSize = targetWidth * targetHeight
        val out = if (reusePixels != null && reusePixels.size == outSize) {
            reusePixels
        } else {
            IntArray(outSize)
        }
        val srcW = source.width
        val srcH = source.height
        val src = source.pixels

        val scaleX = if (targetWidth > 1) (srcW - 1).toFloat() / (targetWidth - 1).toFloat() else 0f
        val scaleY = if (targetHeight > 1) (srcH - 1).toFloat() / (targetHeight - 1).toFloat() else 0f

        for (y in 0 until targetHeight) {
            val fy = y * scaleY
            val y0 = fy.toInt().coerceIn(0, srcH - 1)
            val y1 = (y0 + 1).coerceAtMost(srcH - 1)
            val wy = fy - y0

            val rowOffset = y * targetWidth
            val row0 = y0 * srcW
            val row1 = y1 * srcW

            for (x in 0 until targetWidth) {
                val fx = x * scaleX
                val x0 = fx.toInt().coerceIn(0, srcW - 1)
                val x1 = (x0 + 1).coerceAtMost(srcW - 1)
                val wx = fx - x0

                val p00 = src[row0 + x0]
                val p10 = src[row0 + x1]
                val p01 = src[row1 + x0]
                val p11 = src[row1 + x1]

                val w00 = (1f - wx) * (1f - wy)
                val w10 = wx * (1f - wy)
                val w01 = (1f - wx) * wy
                val w11 = wx * wy

                val r = (((p00 ushr 16) and 0xFF) * w00 +
                    ((p10 ushr 16) and 0xFF) * w10 +
                    ((p01 ushr 16) and 0xFF) * w01 +
                    ((p11 ushr 16) and 0xFF) * w11).roundToInt().coerceIn(0, 255)
                val g = (((p00 ushr 8) and 0xFF) * w00 +
                    ((p10 ushr 8) and 0xFF) * w10 +
                    ((p01 ushr 8) and 0xFF) * w01 +
                    ((p11 ushr 8) and 0xFF) * w11).roundToInt().coerceIn(0, 255)
                val b = ((p00 and 0xFF) * w00 +
                    (p10 and 0xFF) * w10 +
                    (p01 and 0xFF) * w01 +
                    (p11 and 0xFF) * w11).roundToInt().coerceIn(0, 255)

                out[rowOffset + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return PixelBuffer(targetWidth, targetHeight, out)
    }

    fun computeTargetDimensions(
        srcWidth: Int,
        srcHeight: Int,
        maxDimension: Int
    ): Pair<Int, Int> {
        if (srcWidth <= 0 || srcHeight <= 0) return 1 to 1
        val maxSide = maxOf(srcWidth, srcHeight)
        if (maxSide <= maxDimension) return srcWidth to srcHeight
        val scale = maxDimension.toFloat() / maxSide.toFloat()
        val w = (srcWidth * scale).roundToInt().coerceAtLeast(16)
        val h = (srcHeight * scale).roundToInt().coerceAtLeast(16)
        // Ensure even dimensions for hardware encoders if exported later
        val evenW = if (w % 2 == 0) w else w + 1
        val evenH = if (h % 2 == 0) h else h + 1
        return evenW to evenH
    }
}
