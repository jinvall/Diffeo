package com.example.decoding

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.example.processing.DimensionNormalizer
import com.example.processing.PixelBuffer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer
import kotlin.math.roundToInt

data class DecodedVideoFrame(
    val frameIndex: Int,
    val timestampMs: Long,
    val buffer: PixelBuffer
)

sealed class VideoDecodeException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class UnsupportedFormat(message: String) : VideoDecodeException(message)
    class DecoderFailure(message: String, cause: Throwable? = null) : VideoDecodeException(message, cause)
    class SourceUnavailable(message: String, cause: Throwable? = null) : VideoDecodeException(message, cause)
}

/**
 * Incremental CPU-only video frame decoder backed by Android MediaExtractor + MediaCodec.
 *
 * - Never loads the entire video into memory.
 * - Reuses output ARGB buffer across frames to prevent GC thrashing.
 * - Properly handles rotation and YUV_420_888 to ARGB conversion on CPU.
 */
object MediaCodecFrameDecoder {

    /**
     * Extracts exact frame timestamps (presentation timestamps in ms) from the video container
     * without decoding pixels, allowing frame-by-frame stepping and accurate progress estimates.
     */
    fun extractFrameTimestampsMs(context: Context, uri: Uri, maxFramesToIndex: Int = 60_000): List<Long> {
        val extractor = MediaExtractor()
        return try {
            setExtractorDataSource(context, uri, extractor)
            val trackIndex = findVideoTrack(extractor)
            if (trackIndex < 0) return emptyList()
            extractor.selectTrack(trackIndex)
            val timestamps = ArrayList<Long>(512)
            while (timestamps.size < maxFramesToIndex) {
                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs < 0L) break
                timestamps.add(sampleTimeUs / 1000L)
                if (!extractor.advance()) break
            }
            timestamps.sort()
            timestamps
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { extractor.release() }
        }
    }

    /**
     * Decodes a single frame at the requested timestamp (in milliseconds) for reference preview or
     * on-demand inspection, trying MediaCodec first when exact or MediaMetadataRetriever with OPTION_CLOSEST.
     */
    fun decodeSingleFrame(
        context: Context,
        uri: Uri,
        timestampMs: Long,
        targetWidth: Int? = null,
        targetHeight: Int? = null
    ): PixelBuffer {
        val retriever = MediaMetadataRetriever()
        try {
            if (uri.scheme == "file" && uri.path != null) {
                retriever.setDataSource(uri.path!!)
            } else {
                retriever.setDataSource(context, uri)
            }
            val timeUs = (timestampMs.coerceAtLeast(0L)) * 1000L
            val rawBitmap: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 &&
                targetWidth != null && targetHeight != null
            ) {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST,
                    targetWidth,
                    targetHeight
                )
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }

            if (rawBitmap != null) {
                val buffer = PixelBuffer.fromBitmap(rawBitmap)
                rawBitmap.recycle()
                return if (targetWidth != null && targetHeight != null &&
                    (buffer.width != targetWidth || buffer.height != targetHeight)
                ) {
                    DimensionNormalizer.normalizeToMatch(buffer, targetWidth, targetHeight)
                } else {
                    buffer
                }
            }
        } catch (e: SecurityException) {
            throw VideoDecodeException.SourceUnavailable(
                "Permission to read this video file was revoked or unavailable.",
                e
            )
        } catch (_: Exception) {
            // Fall through to MediaCodec single-frame decode
        } finally {
            runCatching { retriever.release() }
        }

        // Fallback via MediaExtractor + MediaCodec seeking to nearest sync then advancing to timestampMs
        return decodeSingleFrameViaMediaCodec(context, uri, timestampMs, targetWidth, targetHeight)
    }

    private fun decodeSingleFrameViaMediaCodec(
        context: Context,
        uri: Uri,
        timestampMs: Long,
        targetWidth: Int?,
        targetHeight: Int?
    ): PixelBuffer {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            setExtractorDataSource(context, uri, extractor)
            val trackIndex = findVideoTrack(extractor)
            if (trackIndex < 0) {
                throw VideoDecodeException.UnsupportedFormat("No video track present in file.")
            }
            extractor.selectTrack(trackIndex)
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: throw VideoDecodeException.UnsupportedFormat("Missing video MIME type.")
            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                format.getInteger(MediaFormat.KEY_ROTATION)
            } else 0
            format.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val targetUs = timestampMs.coerceAtLeast(0L) * 1000L
            extractor.seekTo(targetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var bestFrame: PixelBuffer? = null
            var lastPtsUs = -1L

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(
                                inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            val ptsUs = extractor.sampleTime
                            codec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIdx >= 0 -> {
                        val doRender = bufferInfo.size > 0
                        if (doRender) {
                            val image = codec.getOutputImage(outIdx)
                            val decoded = if (image != null) {
                                val buf = yuvImageToPixelBuffer(image, rotation, targetWidth, targetHeight)
                                image.close()
                                buf
                            } else {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                val outFmt = codec.outputFormat
                                outBuf?.let { yuvBufferToPixelBuffer(it, outFmt, rotation, targetWidth, targetHeight) }
                            }
                            if (decoded != null) {
                                bestFrame = decoded
                                lastPtsUs = bufferInfo.presentationTimeUs
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 ||
                            (bestFrame != null && lastPtsUs >= targetUs)
                        ) {
                            outputDone = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && inputDone -> Unit
                }
            }

            return bestFrame ?: throw VideoDecodeException.DecoderFailure(
                "Decoder produced no frames near ${timestampMs}ms."
            )
        } catch (e: VideoDecodeException) {
            throw e
        } catch (e: SecurityException) {
            throw VideoDecodeException.SourceUnavailable("Video file access permission unavailable.", e)
        } catch (e: Exception) {
            throw VideoDecodeException.DecoderFailure("Failed to decode frame: ${e.message}", e)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Streams decoded frames sequentially from startTimestampMs using MediaExtractor + MediaCodec.
     * Supports sampling intervals, cancellation via coroutine check, pause callback, and bounded memory reuse.
     */
    suspend fun decodeFramesIncrementally(
        context: Context,
        uri: Uri,
        startTimestampMs: Long = 0L,
        scanEveryFrame: Boolean,
        samplingIntervalMs: Long,
        targetWidth: Int,
        targetHeight: Int,
        onPausedCheck: suspend () -> Unit,
        onFrameDecoded: suspend (frameIndex: Int, timestampMs: Long, buffer: PixelBuffer, skippedSinceLast: Int) -> Unit
    ): Pair<Int, Int> {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val reusablePixels = IntArray(targetWidth * targetHeight)
        var analyzedCount = 0
        var skippedCount = 0

        try {
            setExtractorDataSource(context, uri, extractor)
            val trackIndex = findVideoTrack(extractor)
            if (trackIndex < 0) {
                throw VideoDecodeException.UnsupportedFormat("No video track found in comparison video.")
            }
            extractor.selectTrack(trackIndex)
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: throw VideoDecodeException.UnsupportedFormat("Missing video MIME type.")
            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                format.getInteger(MediaFormat.KEY_ROTATION)
            } else 0
            format.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )

            codec = try {
                MediaCodec.createDecoderByType(mime)
            } catch (e: Exception) {
                throw VideoDecodeException.UnsupportedFormat("Codec $mime is not supported by this device: ${e.message}")
            }
            codec.configure(format, null, null, 0)
            codec.start()

            if (startTimestampMs > 0L) {
                extractor.seekTo(startTimestampMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var rawFrameIdx = 0
            var nextAllowedTimestampMs = startTimestampMs
            var pendingSkipped = 0
            var timeoutRetries = 0

            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                onPausedCheck()
                currentCoroutineContext().ensureActive()

                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(
                                inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            val ptsUs = extractor.sampleTime
                            codec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIdx >= 0 -> {
                        timeoutRetries = 0
                        val ptsMs = (bufferInfo.presentationTimeUs / 1000L).coerceAtLeast(0L)
                        val hasData = bufferInfo.size > 0

                        if (hasData && ptsMs >= startTimestampMs) {
                            val shouldAnalyze = scanEveryFrame || ptsMs >= nextAllowedTimestampMs
                            if (shouldAnalyze) {
                                val image = codec.getOutputImage(outIdx)
                                val decoded = if (image != null) {
                                    val buf = yuvImageToPixelBuffer(
                                        image, rotation, targetWidth, targetHeight, reusablePixels
                                    )
                                    image.close()
                                    buf
                                } else {
                                    val outBuf = codec.getOutputBuffer(outIdx)
                                    val outFmt = codec.outputFormat
                                    outBuf?.let {
                                        yuvBufferToPixelBuffer(
                                            it, outFmt, rotation, targetWidth, targetHeight, reusablePixels
                                        )
                                    }
                                }
                                codec.releaseOutputBuffer(outIdx, false)

                                if (decoded != null) {
                                    onFrameDecoded(rawFrameIdx, ptsMs, decoded, pendingSkipped)
                                    analyzedCount++
                                    pendingSkipped = 0
                                    if (!scanEveryFrame) {
                                        nextAllowedTimestampMs = ptsMs + samplingIntervalMs
                                    }
                                }
                            } else {
                                codec.releaseOutputBuffer(outIdx, false)
                                skippedCount++
                                pendingSkipped++
                            }
                            rawFrameIdx++
                        } else {
                            codec.releaseOutputBuffer(outIdx, false)
                        }

                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (inputDone) {
                            timeoutRetries++
                            if (timeoutRetries > 120) {
                                outputDone = true
                            }
                        }
                    }
                }
            }
            return analyzedCount to skippedCount
        } catch (e: VideoDecodeException) {
            throw e
        } catch (e: SecurityException) {
            throw VideoDecodeException.SourceUnavailable(
                "Access to the comparison video was revoked or denied.",
                e
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw VideoDecodeException.DecoderFailure(
                "Video decoding failed: ${e.message ?: "Unknown codec error"}",
                e
            )
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun setExtractorDataSource(context: Context, uri: Uri, extractor: MediaExtractor) {
        if (uri.scheme == "file" && uri.path != null) {
            extractor.setDataSource(uri.path!!)
        } else {
            extractor.setDataSource(context, uri, null)
        }
    }

    private fun findVideoTrack(extractor: MediaExtractor): Int {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith("video/")) return i
        }
        return -1
    }

    internal fun yuvImageToPixelBuffer(
        image: Image,
        rotationDegrees: Int,
        targetWidth: Int?,
        targetHeight: Int?,
        reuseOutPixels: IntArray? = null
    ): PixelBuffer? {
        if (image.format != ImageFormat.YUV_420_888 || image.planes.size < 3) {
            return null
        }
        val srcW = image.width
        val srcH = image.height
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride

        val rot = ((rotationDegrees % 360) + 360) % 360
        val orientedW = if (rot == 90 || rot == 270) srcH else srcW
        val orientedH = if (rot == 90 || rot == 270) srcW else srcH

        val dstW = targetWidth ?: orientedW
        val dstH = targetHeight ?: orientedH
        val outPixels = if (reuseOutPixels != null && reuseOutPixels.size == dstW * dstH) {
            reuseOutPixels
        } else {
            IntArray(dstW * dstH)
        }

        val scaleX = orientedW.toFloat() / dstW.toFloat()
        val scaleY = orientedH.toFloat() / dstH.toFloat()

        for (dy in 0 until dstH) {
            val oy = (dy * scaleY).toInt().coerceIn(0, orientedH - 1)
            val outRowOffset = dy * dstW
            for (dx in 0 until dstW) {
                val ox = (dx * scaleX).toInt().coerceIn(0, orientedW - 1)

                val sx: Int
                val sy: Int
                when (rot) {
                    90 -> {
                        sx = oy
                        sy = srcH - 1 - ox
                    }
                    180 -> {
                        sx = srcW - 1 - ox
                        sy = srcH - 1 - oy
                    }
                    270 -> {
                        sx = srcW - 1 - oy
                        sy = ox
                    }
                    else -> {
                        sx = ox
                        sy = oy
                    }
                }

                val yIndex = sy * yRowStride + sx * yPixelStride
                val uvX = sx ushr 1
                val uvY = sy ushr 1
                val uIndex = uvY * uRowStride + uvX * uPixelStride
                val vIndex = uvY * vRowStride + uvX * vPixelStride

                val yVal = (yBuf.get(yIndex).toInt() and 0xFF) - 16
                val uVal = (uBuf.get(uIndex).toInt() and 0xFF) - 128
                val vVal = (vBuf.get(vIndex).toInt() and 0xFF) - 128

                val y1192 = 1192 * yVal.coerceAtLeast(0)
                var r = y1192 + 1634 * vVal
                var g = y1192 - 833 * vVal - 400 * uVal
                var b = y1192 + 2066 * uVal

                r = (r shr 10).coerceIn(0, 255)
                g = (g shr 10).coerceIn(0, 255)
                b = (b shr 10).coerceIn(0, 255)

                outPixels[outRowOffset + dx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return PixelBuffer(dstW, dstH, outPixels)
    }

    private fun yuvBufferToPixelBuffer(
        buffer: ByteBuffer,
        format: MediaFormat,
        rotationDegrees: Int,
        targetWidth: Int?,
        targetHeight: Int?,
        reuseOutPixels: IntArray? = null
    ): PixelBuffer? {
        val srcW = if (format.containsKey(MediaFormat.KEY_WIDTH)) format.getInteger(MediaFormat.KEY_WIDTH) else return null
        val srcH = if (format.containsKey(MediaFormat.KEY_HEIGHT)) format.getInteger(MediaFormat.KEY_HEIGHT) else return null
        val stride = if (format.containsKey(MediaFormat.KEY_STRIDE)) format.getInteger(MediaFormat.KEY_STRIDE) else srcW
        val sliceH = if (format.containsKey(MediaFormat.KEY_SLICE_HEIGHT)) format.getInteger(MediaFormat.KEY_SLICE_HEIGHT) else srcH
        val colorFormat = if (format.containsKey(MediaFormat.KEY_COLOR_FORMAT)) format.getInteger(MediaFormat.KEY_COLOR_FORMAT) else 0

        val isSemiPlanar = colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar ||
            colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420PackedSemiPlanar

        val rot = ((rotationDegrees % 360) + 360) % 360
        val orientedW = if (rot == 90 || rot == 270) srcH else srcW
        val orientedH = if (rot == 90 || rot == 270) srcW else srcH

        val dstW = targetWidth ?: orientedW
        val dstH = targetHeight ?: orientedH
        val outPixels = if (reuseOutPixels != null && reuseOutPixels.size == dstW * dstH) {
            reuseOutPixels
        } else {
            IntArray(dstW * dstH)
        }

        val yPlaneSize = stride * sliceH
        val uvPlaneSize = (stride / 2) * (sliceH / 2)
        val scaleX = orientedW.toFloat() / dstW.toFloat()
        val scaleY = orientedH.toFloat() / dstH.toFloat()

        val limit = buffer.limit()
        for (dy in 0 until dstH) {
            val oy = (dy * scaleY).toInt().coerceIn(0, orientedH - 1)
            val outRow = dy * dstW
            for (dx in 0 until dstW) {
                val ox = (dx * scaleX).toInt().coerceIn(0, orientedW - 1)
                val sx: Int
                val sy: Int
                when (rot) {
                    90 -> {
                        sx = oy
                        sy = srcH - 1 - ox
                    }
                    180 -> {
                        sx = srcW - 1 - ox
                        sy = srcH - 1 - oy
                    }
                    270 -> {
                        sx = srcW - 1 - oy
                        sy = ox
                    }
                    else -> {
                        sx = ox
                        sy = oy
                    }
                }
                val yIdx = (sy * stride + sx).coerceIn(0, limit - 1)
                val uVal: Int
                val vVal: Int
                if (isSemiPlanar) {
                    val uvBase = yPlaneSize + (sy ushr 1) * stride + ((sx ushr 1) shl 1)
                    uVal = if (uvBase < limit) (buffer.get(uvBase).toInt() and 0xFF) - 128 else 0
                    vVal = if (uvBase + 1 < limit) (buffer.get(uvBase + 1).toInt() and 0xFF) - 128 else 0
                } else {
                    val uvOffset = (sy ushr 1) * (stride / 2) + (sx ushr 1)
                    val uIdx = (yPlaneSize + uvOffset).coerceIn(0, limit - 1)
                    val vIdx = (yPlaneSize + uvPlaneSize + uvOffset).coerceIn(0, limit - 1)
                    uVal = (buffer.get(uIdx).toInt() and 0xFF) - 128
                    vVal = (buffer.get(vIdx).toInt() and 0xFF) - 128
                }
                val yVal = (buffer.get(yIdx).toInt() and 0xFF) - 16
                val y1192 = 1192 * yVal.coerceAtLeast(0)
                val r = ((y1192 + 1634 * vVal) shr 10).coerceIn(0, 255)
                val g = ((y1192 - 833 * vVal - 400 * uVal) shr 10).coerceIn(0, 255)
                val b = ((y1192 + 2066 * uVal) shr 10).coerceIn(0, 255)
                outPixels[outRow + dx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return PixelBuffer(dstW, dstH, outPixels)
    }
}
