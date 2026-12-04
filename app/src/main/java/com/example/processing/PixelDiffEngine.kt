package com.example.processing

import android.graphics.Bitmap
import com.example.domain.model.PixelBounds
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
 *
 * Supports optional region-of-interest (ROI) masking so statistics and masks can be scoped
 * to one or two user-selected inspection regions (such as a butt joint).
 */
object PixelDiffEngine {

    fun compare(
        reference: PixelBuffer,
        comparison: PixelBuffer,
        threshold: Int,
        activeRegions: List<PixelBounds>? = null,
        roiMask: BooleanArray? = null,
        reuseRawDiff: ByteArray? = null,
        reuseBinaryMask: ByteArray? = null
    ): PixelDiffResult {
        require(reference.width == comparison.width && reference.height == comparison.height) {
            "Buffers must share dimensions (${reference.width}x${reference.height} vs ${comparison.width}x${comparison.height})"
        }
        val clampedThreshold = threshold.coerceIn(0, 255)
        val w = reference.width
        val h = reference.height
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
        var evaluatedPixels = 0

        if (roiMask != null && roiMask.size == total) {
            rawDiff.fill(0)
            mask.fill(0)
            for (i in 0 until total) {
                if (!roiMask[i]) continue
                evaluatedPixels++
                val p1 = refPixels[i]
                val p2 = compPixels[i]
                val d = max(
                    abs(((p1 ushr 16) and 0xFF) - ((p2 ushr 16) and 0xFF)),
                    max(
                        abs(((p1 ushr 8) and 0xFF) - ((p2 ushr 8) and 0xFF)),
                        abs((p1 and 0xFF) - (p2 and 0xFF))
                    )
                )
                rawDiff[i] = d.toByte()
                sumDiff += d
                if (d > maxDiff) maxDiff = d
                if (d > clampedThreshold) {
                    mask[i] = 1
                    changedCount++
                }
            }
        } else if (activeRegions.isNullOrEmpty()) {
            evaluatedPixels = total
            for (i in 0 until total) {
                val p1 = refPixels[i]
                val p2 = compPixels[i]

                val r1 = (p1 ushr 16) and 0xFF
                val g1 = (p1 ushr 8) and 0xFF
                val b1 = p1 and 0xFF

                val r2 = (p2 ushr 16) and 0xFF
                val g2 = (p2 ushr 8) and 0xFF
                val b2 = p2 and 0xFF

                val d = max(abs(r1 - r2), max(abs(g1 - g2), abs(b1 - b2)))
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
        } else {
            rawDiff.fill(0)
            mask.fill(0)
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    var inside = false
                    for (r in activeRegions) {
                        if (r.contains(x, y)) {
                            inside = true
                            break
                        }
                    }
                    if (!inside) continue

                    val i = row + x
                    evaluatedPixels++
                    val p1 = refPixels[i]
                    val p2 = compPixels[i]

                    val d = max(
                        abs(((p1 ushr 16) and 0xFF) - ((p2 ushr 16) and 0xFF)),
                        max(
                            abs(((p1 ushr 8) and 0xFF) - ((p2 ushr 8) and 0xFF)),
                            abs((p1 and 0xFF) - (p2 and 0xFF))
                        )
                    )
                    rawDiff[i] = d.toByte()
                    sumDiff += d
                    if (d > maxDiff) maxDiff = d
                    if (d > clampedThreshold) {
                        mask[i] = 1
                        changedCount++
                    }
                }
            }
        }

        val denom = evaluatedPixels.coerceAtLeast(1)
        val pct = (changedCount.toDouble() / denom.toDouble()) * 100.0
        val avg = sumDiff.toDouble() / denom.toDouble()

        return PixelDiffResult(
            width = w,
            height = h,
            rawDiffValues = rawDiff,
            binaryMask = mask,
            changedPixels = changedCount,
            totalPixels = evaluatedPixels,
            changedPercentage = pct,
            averageDifference = avg,
            maxDifference = maxDiff
        )
    }

    /**
     * Expands a binary diff mask by [bufferPx] pixels using a fast 2-pass 8-neighbor Chamfer (2,3)
     * distance transform in O(W * H) time regardless of buffer radius.
     */
    fun buildBufferedMask(
        binaryMask: ByteArray,
        width: Int,
        height: Int,
        bufferPx: Int
    ): BooleanArray {
        val total = width * height
        if (total <= 0 || binaryMask.size != total) return BooleanArray(binaryMask.size)
        val clampedBuffer = bufferPx.coerceIn(0, 64)
        if (clampedBuffer == 0) {
            return BooleanArray(total) { binaryMask[it].toInt() != 0 }
        }

        val maxDist = clampedBuffer * 2
        val inf = maxDist + 16
        val dist = IntArray(total)
        var hasChanged = false
        for (i in 0 until total) {
            if (binaryMask[i].toInt() != 0) {
                dist[i] = 0
                hasChanged = true
            } else {
                dist[i] = inf
            }
        }
        if (!hasChanged) return BooleanArray(total)

        // Forward pass
        for (y in 0 until height) {
            val row = y * width
            val prevRow = row - width
            for (x in 0 until width) {
                val idx = row + x
                var d = dist[idx]
                if (d == 0) continue
                if (x > 0) {
                    val cand = dist[idx - 1] + 2
                    if (cand < d) d = cand
                }
                if (y > 0) {
                    val up = dist[prevRow + x] + 2
                    if (up < d) d = up
                    if (x > 0) {
                        val upLeft = dist[prevRow + x - 1] + 3
                        if (upLeft < d) d = upLeft
                    }
                    if (x + 1 < width) {
                        val upRight = dist[prevRow + x + 1] + 3
                        if (upRight < d) d = upRight
                    }
                }
                dist[idx] = d
            }
        }

        // Backward pass
        for (y in height - 1 downTo 0) {
            val row = y * width
            val nextRow = row + width
            for (x in width - 1 downTo 0) {
                val idx = row + x
                var d = dist[idx]
                if (d == 0) continue
                if (x + 1 < width) {
                    val cand = dist[idx + 1] + 2
                    if (cand < d) d = cand
                }
                if (y + 1 < height) {
                    val down = dist[nextRow + x] + 2
                    if (down < d) d = down
                    if (x + 1 < width) {
                        val downRight = dist[nextRow + x + 1] + 3
                        if (downRight < d) d = downRight
                    }
                    if (x > 0) {
                        val downLeft = dist[nextRow + x - 1] + 3
                        if (downLeft < d) d = downLeft
                    }
                }
                dist[idx] = d
            }
        }

        return BooleanArray(total) { dist[it] <= maxDist }
    }

    fun renderComparisonIsolatedPixels(
        comparisonPixels: IntArray,
        binaryMask: ByteArray,
        width: Int,
        height: Int,
        isolateDiffOnly: Boolean,
        bufferPx: Int = 0,
        outPixels: IntArray = IntArray(comparisonPixels.size)
    ): IntArray {
        if (!isolateDiffOnly || width <= 0 || height <= 0 || binaryMask.size != comparisonPixels.size) {
            comparisonPixels.copyInto(outPixels)
            return outPixels
        }
        val visible = buildBufferedMask(binaryMask, width, height, bufferPx)
        for (i in comparisonPixels.indices) {
            outPixels[i] = if (visible[i]) comparisonPixels[i] else 0xFF000000.toInt()
        }
        return outPixels
    }

    fun renderAbsoluteDiffPixels(
        rawDiffValues: ByteArray,
        gainMultiplier: Int = 1,
        outPixels: IntArray = IntArray(rawDiffValues.size),
        binaryMask: ByteArray? = null,
        width: Int = 0,
        height: Int = 0,
        isolateDiffOnly: Boolean = false,
        bufferPx: Int = 0
    ): IntArray {
        val gain = gainMultiplier.coerceIn(1, 16)
        val visible = if (isolateDiffOnly && binaryMask != null && width > 0 && height > 0 && binaryMask.size == rawDiffValues.size) {
            buildBufferedMask(binaryMask, width, height, bufferPx)
        } else null

        for (i in rawDiffValues.indices) {
            if (visible != null && !visible[i]) {
                outPixels[i] = 0xFF000000.toInt()
                continue
            }
            val d = ((rawDiffValues[i].toInt() and 0xFF) * gain).coerceIn(0, 255)
            if (visible != null && binaryMask != null && binaryMask[i].toInt() == 0 && bufferPx > 0) {
                val r = (d + 14).coerceAtMost(255)
                val g = (d + 22).coerceAtMost(255)
                val b = (d + 28).coerceAtMost(255)
                outPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            } else {
                outPixels[i] = (0xFF shl 24) or (d shl 16) or (d shl 8) or d
            }
        }
        return outPixels
    }

    fun renderBinaryMaskPixels(
        binaryMask: ByteArray,
        outPixels: IntArray = IntArray(binaryMask.size),
        width: Int = 0,
        height: Int = 0,
        isolateDiffOnly: Boolean = false,
        bufferPx: Int = 0
    ): IntArray {
        val visible = if (isolateDiffOnly && bufferPx > 0 && width > 0 && height > 0) {
            buildBufferedMask(binaryMask, width, height, bufferPx)
        } else null

        for (i in binaryMask.indices) {
            outPixels[i] = when {
                binaryMask[i].toInt() != 0 -> 0xFFFFFFFF.toInt()
                visible != null && visible[i] -> 0xFF334155.toInt()
                else -> 0xFF000000.toInt()
            }
        }
        return outPixels
    }

    fun renderColorOverlayPixels(
        comparisonPixels: IntArray,
        rawDiffValues: ByteArray,
        binaryMask: ByteArray,
        gainMultiplier: Int = 1,
        outPixels: IntArray = IntArray(comparisonPixels.size),
        width: Int = 0,
        height: Int = 0,
        isolateDiffOnly: Boolean = false,
        bufferPx: Int = 0
    ): IntArray {
        val gain = gainMultiplier.coerceIn(1, 16)
        val visible = if (isolateDiffOnly && width > 0 && height > 0 && binaryMask.size == comparisonPixels.size) {
            buildBufferedMask(binaryMask, width, height, bufferPx)
        } else null

        for (i in comparisonPixels.indices) {
            val base = comparisonPixels[i]
            val r = (base ushr 16) and 0xFF
            val g = (base ushr 8) and 0xFF
            val b = base and 0xFF

            if (binaryMask[i].toInt() == 0) {
                if (visible != null) {
                    if (!visible[i]) {
                        outPixels[i] = 0xFF000000.toInt()
                    } else {
                        val br = (r * 0.90f).roundToInt()
                        val bg = (g * 0.90f).roundToInt()
                        val bb = (b * 0.90f).roundToInt()
                        outPixels[i] = (0xFF shl 24) or (br shl 16) or (bg shl 8) or bb
                    }
                } else {
                    val dr = (r * 0.55f).roundToInt()
                    val dg = (g * 0.55f).roundToInt()
                    val db = (b * 0.55f).roundToInt()
                    outPixels[i] = (0xFF shl 24) or (dr shl 16) or (dg shl 8) or db
                }
            } else {
                val d = ((rawDiffValues[i].toInt() and 0xFF) * gain).coerceIn(0, 255)
                val norm = (d / 255f).coerceIn(0f, 1f)
                val hr: Int
                val hg: Int
                val hb: Int
                if (norm < 0.5f) {
                    val t = norm * 2f
                    hr = (0 + 255 * t).roundToInt()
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

    /**
     * Draws clean 2-pixel border outlines for Zone A (Cyan) and optional Zone B (Amber/Coral)
     * directly onto an ARGB pixel buffer for visual inspection and exported images.
     */
    fun drawRoiBorders(
        pixels: IntArray,
        width: Int,
        height: Int,
        primaryRoi: PixelBounds?,
        secondaryRoi: PixelBounds? = null
    ) {
        primaryRoi?.let { drawRectOutline(pixels, width, height, it, 0xFF22D3EE.toInt()) }
        secondaryRoi?.let { drawRectOutline(pixels, width, height, it, 0xFFFBBF24.toInt()) }
    }

    private fun drawRectOutline(
        pixels: IntArray,
        w: Int,
        h: Int,
        rect: PixelBounds,
        color: Int
    ) {
        val x0 = rect.left.coerceIn(0, w - 1)
        val x1 = (rect.right - 1).coerceIn(x0, w - 1)
        val y0 = rect.top.coerceIn(0, h - 1)
        val y1 = (rect.bottom - 1).coerceIn(y0, h - 1)

        for (t in 0..1) {
            val topY = (y0 + t).coerceAtMost(y1)
            val botY = (y1 - t).coerceAtLeast(y0)
            for (x in x0..x1) {
                pixels[topY * w + x] = color
                pixels[botY * w + x] = color
            }
            val leftX = (x0 + t).coerceAtMost(x1)
            val rightX = (x1 - t).coerceAtLeast(x0)
            for (y in y0..y1) {
                pixels[y * w + leftX] = color
                pixels[y * w + rightX] = color
            }
        }
    }
}
