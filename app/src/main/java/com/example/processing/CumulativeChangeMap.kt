package com.example.processing

import com.example.domain.model.ChangedRegion
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.roundToInt

/**
 * Tracks cumulative pixel changes across all analyzed frames using logical OR:
 *   cumulativeMask[i] = cumulativeMask[i] OR frameMask[i]
 * Also records the first-detection timestamp (ms) for each changed pixel.
 */
class CumulativeChangeMap(
    val width: Int,
    val height: Int,
    val cumulativeMask: ByteArray = ByteArray(width * height),
    val firstDetectionTimestampMs: LongArray = LongArray(width * height) { -1L },
    evaluatedPixelCount: Int = width * height
) {
    val totalPixels: Int = width * height
    val denominatorPixels: Int = evaluatedPixelCount.coerceIn(1, totalPixels)
    var cumulativeChangedPixels: Int = cumulativeMask.count { it.toInt() != 0 }
        private set

    val cumulativePercentage: Double
        get() = ((cumulativeChangedPixels.toDouble() / denominatorPixels.toDouble()) * 100.0).coerceAtMost(100.0)

    fun accumulate(frameBinaryMask: ByteArray, timestampMs: Long) {
        require(frameBinaryMask.size == totalPixels) {
            "Mask size (${frameBinaryMask.size}) must equal totalPixels ($totalPixels)"
        }
        val safeTs = timestampMs.coerceAtLeast(0L)
        for (i in 0 until totalPixels) {
            if (frameBinaryMask[i].toInt() != 0 && cumulativeMask[i].toInt() == 0) {
                cumulativeMask[i] = 1
                firstDetectionTimestampMs[i] = safeTs
                cumulativeChangedPixels++
            }
        }
    }

    fun detectCumulativeRegions(
        minRegionSizePixels: Int,
        sensitivity: Float
    ): List<ChangedRegion> {
        val rawRegions = RegionDetector(width, height).detectRegions(
            binaryMask = cumulativeMask,
            width = width,
            height = height,
            minRegionSizePixels = minRegionSizePixels,
            sensitivity = sensitivity,
            timestampMs = 0L
        )
        return rawRegions.map { region ->
            var earliest = Long.MAX_VALUE
            for (y in region.minY..region.maxY) {
                val row = y * width
                for (x in region.minX..region.maxX) {
                    val idx = row + x
                    if (cumulativeMask[idx].toInt() != 0) {
                        val ts = firstDetectionTimestampMs[idx]
                        if (ts in 0L until earliest) {
                            earliest = ts
                        }
                    }
                }
            }
            region.copy(
                firstDetectedTimestampMs = if (earliest == Long.MAX_VALUE) 0L else earliest
            )
        }
    }

    fun renderCumulativeBinaryPixels(
        outPixels: IntArray = IntArray(totalPixels),
        isolateDiffOnly: Boolean = false,
        bufferPx: Int = 0
    ): IntArray {
        return PixelDiffEngine.renderBinaryMaskPixels(
            binaryMask = cumulativeMask,
            outPixels = outPixels,
            width = width,
            height = height,
            isolateDiffOnly = isolateDiffOnly,
            bufferPx = bufferPx
        )
    }

    /**
     * Renders a visual cumulative change heatmap over the reference frame:
     * unchanged pixels are dimmed to 45% brightness (or blacked out outside [bufferPx] when [isolateDiffOnly] is true);
     * cumulative changed pixels are colored by detection recency (#FF2A6D coral -> #00E5FF cyan).
     */
    fun renderCumulativeOverlayPixels(
        referencePixels: IntArray,
        maxTimestampMs: Long,
        outPixels: IntArray = IntArray(totalPixels),
        isolateDiffOnly: Boolean = false,
        bufferPx: Int = 0
    ): IntArray {
        require(referencePixels.size == totalPixels)
        val span = maxTimestampMs.coerceAtLeast(1L).toFloat()
        val visible = if (isolateDiffOnly) {
            PixelDiffEngine.buildBufferedMask(cumulativeMask, width, height, bufferPx)
        } else null

        for (i in 0 until totalPixels) {
            val base = referencePixels[i]
            val r = (base ushr 16) and 0xFF
            val g = (base ushr 8) and 0xFF
            val b = base and 0xFF

            if (cumulativeMask[i].toInt() == 0) {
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
                    val dr = (r * 0.45f).roundToInt()
                    val dg = (g * 0.45f).roundToInt()
                    val db = (b * 0.45f).roundToInt()
                    outPixels[i] = (0xFF shl 24) or (dr shl 16) or (dg shl 8) or db
                }
            } else {
                val ts = firstDetectionTimestampMs[i].coerceAtLeast(0L)
                val t = (ts / span).coerceIn(0f, 1f)
                // Early detections: Vivid Coral/Magenta (#FF2A6D); Later detections: Precision Cyan (#00E5FF)
                val hr = (255 * (1f - t) + 0 * t).roundToInt()
                val hg = (42 * (1f - t) + 229 * t).roundToInt()
                val hb = (109 * (1f - t) + 255 * t).roundToInt()
                val alpha = 0.80f
                val inv = 1f - alpha
                val outR = (r * inv + hr * alpha).roundToInt().coerceIn(0, 255)
                val outG = (g * inv + hg * alpha).roundToInt().coerceIn(0, 255)
                val outB = (b * inv + hb * alpha).roundToInt().coerceIn(0, 255)
                outPixels[i] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
        return outPixels
    }

    fun toCompressedBytes(): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(GZIPOutputStream(baos)).use { out ->
            out.writeInt(width)
            out.writeInt(height)
            out.write(cumulativeMask)
            for (ts in firstDetectionTimestampMs) {
                out.writeLong(ts)
            }
        }
        return baos.toByteArray()
    }

    companion object {
        fun fromCompressedBytes(bytes: ByteArray): CumulativeChangeMap {
            DataInputStream(GZIPInputStream(ByteArrayInputStream(bytes))).use { input ->
                val w = input.readInt()
                val h = input.readInt()
                val total = w * h
                val mask = ByteArray(total)
                input.readFully(mask)
                val ts = LongArray(total) { input.readLong() }
                return CumulativeChangeMap(w, h, mask, ts)
            }
        }
    }
}
