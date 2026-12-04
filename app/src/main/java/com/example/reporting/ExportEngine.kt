package com.example.reporting

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.util.Base64
import com.example.decoding.MediaCodecFrameDecoder
import com.example.domain.model.AnalysisRunDetail
import com.example.domain.model.FrameDiffStats
import com.example.processing.CumulativeChangeMap
import com.example.processing.FrameComparisonPipeline
import com.example.processing.PixelBuffer
import com.example.processing.PixelDiffEngine
import com.example.processing.RoiMaskHelper
import com.example.storage.ArtifactStorage
import com.example.utils.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStreamWriter

@Serializable
data class JsonExportPayload(
    val tool: String = "Video Pixel Diff",
    val analysisName: String,
    val analysisDateIso: String,
    val referenceVideoName: String,
    val referenceTimestampMs: Long,
    val comparisonVideoName: String,
    val imageWidth: Int,
    val imageHeight: Int,
    val threshold: Int,
    val scanEveryFrame: Boolean,
    val samplingIntervalMs: Long,
    val enableBrightnessNormalization: Boolean,
    val enableImageAlignment: Boolean,
    val minRegionSizePixels: Int,
    val regionSensitivity: Float,
    val framesAnalyzed: Int,
    val framesSkipped: Int,
    val cumulativeChangedPixels: Int,
    val totalPixels: Int,
    val cumulativePercentage: Double,
    val peakFrameTimestampMs: Long,
    val peakFrameChangedPercentage: Double,
    val frames: List<FrameDiffStats>
)

/**
 * Exports all required image, video, tabular, structured, and HTML outputs via Storage Access Framework URIs.
 * Never modifies or overwrites source video files.
 */
class ExportEngine(
    private val context: Context,
    private val artifactStorage: ArtifactStorage
) {
    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    suspend fun exportPngToUri(bitmap: Bitmap, destUri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val os = context.contentResolver.openOutputStream(destUri)
                ?: throw IllegalStateException("Could not open destination output stream.")
            os.use { stream ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    throw IllegalStateException("PNG compression failed.")
                }
            }
        }
    }

    suspend fun exportCsvToUri(run: AnalysisRunDetail, destUri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val csv = buildCsvContent(run)
            writeTextToUri(destUri, csv)
        }
    }

    fun buildCsvContent(run: AnalysisRunDetail): String {
        val sb = StringBuilder()
        sb.appendLine("# Video Pixel Diff Report")
        sb.appendLine("# Analysis Name,${escapeCsv(run.analysisName)}")
        sb.appendLine("# Analysis Date,${FormatUtils.formatDateTime(run.createdAtEpochMs)}")
        sb.appendLine("# Reference Video,${escapeCsv(run.referenceVideo.displayName)}")
        sb.appendLine("# Reference Timestamp Ms,${run.referenceTimestampMs}")
        sb.appendLine("# Comparison Video,${escapeCsv(run.comparisonVideo.displayName)}")
        sb.appendLine("# Dimensions,${run.analysisWidth}x${run.analysisHeight}")
        sb.appendLine("# Threshold,${run.settings.threshold}")
        sb.appendLine("# Exhaustive Scan,${run.settings.scanEveryFrame}")
        sb.appendLine("# Sampling Interval Ms,${run.settings.samplingIntervalMs}")
        sb.appendLine("# Brightness Normalization,${run.settings.enableBrightnessNormalization}")
        sb.appendLine("# Image Alignment,${run.settings.enableImageAlignment}")
        sb.appendLine("# Min Region Size Px,${run.settings.minRegionSizePixels}")
        sb.appendLine("# Single Video Source,${run.settings.useSingleVideoSource}")
        sb.appendLine("# Region Mode,${run.settings.regionMode.label}")
        sb.appendLine("# Region Shape,${run.settings.primaryRoi.shapeType.label}")
        sb.appendLine("# Sub-Pixel Tracking,${run.settings.enableSubPixelTracking}")
        sb.appendLine("# Micro-Motion Alert Threshold Px,${run.settings.microMotionThresholdPx}")
        sb.appendLine("# Peak Micro-Motion Px,${String.format(java.util.Locale.US, "%.3f", run.summary.peakMicroMotionPx)}")
        sb.appendLine("# Micro-Movement Frames,${run.summary.microMovementFrameCount}")
        sb.appendLine("# Frames Analyzed,${run.summary.framesAnalyzed}")
        sb.appendLine("# Frames Skipped,${run.summary.framesSkipped}")
        sb.appendLine("# Cumulative Changed Pixels,${run.summary.cumulativeChangedPixels}")
        sb.appendLine("# Cumulative Changed Pct,${String.format(java.util.Locale.US, "%.4f", run.summary.cumulativePercentage)}")
        sb.appendLine("frame_index,timestamp_ms,timestamp_formatted,changed_pixels,total_pixels,changed_percentage,average_difference,max_difference,detected_region_count,alignment_success,alignment_dx,alignment_dy,zone_a_dx_px,zone_a_dy_px,zone_a_mag_px,relative_joint_dx_px,relative_joint_dy_px,relative_joint_mag_px,micro_movement_detected")
        for (f in run.frames) {
            val alSuccess = f.alignmentResult?.success?.toString() ?: "n/a"
            val alDx = f.alignmentResult?.dx ?: 0
            val alDy = f.alignmentResult?.dy ?: 0
            val mm = f.microMotion
            val aDx = mm?.primaryShift?.dx ?: 0f
            val aDy = mm?.primaryShift?.dy ?: 0f
            val aMag = mm?.primaryShift?.magnitudePx ?: 0f
            val rDx = mm?.relativeShiftDx ?: 0f
            val rDy = mm?.relativeShiftDy ?: 0f
            val rMag = mm?.relativeMagnitudePx ?: 0f
            val mmFlag = mm?.microMovementDetected ?: false
            sb.appendLine(
                "${f.frameIndex},${f.timestampMs},${FormatUtils.formatTimestampMs(f.timestampMs)}," +
                    "${f.changedPixels},${f.totalPixels},${String.format(java.util.Locale.US, "%.4f", f.changedPercentage)}," +
                    "${String.format(java.util.Locale.US, "%.4f", f.averageDifference)},${f.maxDifference}," +
                    "${f.detectedRegionCount},$alSuccess,$alDx,$alDy," +
                    "${String.format(java.util.Locale.US, "%.3f", aDx)},${String.format(java.util.Locale.US, "%.3f", aDy)},${String.format(java.util.Locale.US, "%.3f", aMag)}," +
                    "${String.format(java.util.Locale.US, "%.3f", rDx)},${String.format(java.util.Locale.US, "%.3f", rDy)},${String.format(java.util.Locale.US, "%.3f", rMag)},$mmFlag"
            )
        }
        return sb.toString()
    }

    suspend fun exportJsonToUri(run: AnalysisRunDetail, destUri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonContent(run)
            writeTextToUri(destUri, payload)
        }
    }

    fun buildJsonContent(run: AnalysisRunDetail): String {
        val payload = JsonExportPayload(
            analysisName = run.analysisName,
            analysisDateIso = FormatUtils.formatDateTime(run.createdAtEpochMs),
            referenceVideoName = run.referenceVideo.displayName,
            referenceTimestampMs = run.referenceTimestampMs,
            comparisonVideoName = run.comparisonVideo.displayName,
            imageWidth = run.analysisWidth,
            imageHeight = run.analysisHeight,
            threshold = run.settings.threshold,
            scanEveryFrame = run.settings.scanEveryFrame,
            samplingIntervalMs = run.settings.samplingIntervalMs,
            enableBrightnessNormalization = run.settings.enableBrightnessNormalization,
            enableImageAlignment = run.settings.enableImageAlignment,
            minRegionSizePixels = run.settings.minRegionSizePixels,
            regionSensitivity = run.settings.regionSensitivity,
            framesAnalyzed = run.summary.framesAnalyzed,
            framesSkipped = run.summary.framesSkipped,
            cumulativeChangedPixels = run.summary.cumulativeChangedPixels,
            totalPixels = run.summary.totalPixels,
            cumulativePercentage = run.summary.cumulativePercentage,
            peakFrameTimestampMs = run.summary.peakFrameTimestampMs,
            peakFrameChangedPercentage = run.summary.peakFrameChangedPercentage,
            frames = run.frames
        )
        return json.encodeToString(payload)
    }

    suspend fun exportHtmlToUri(
        run: AnalysisRunDetail,
        peakOverlayBitmap: Bitmap?,
        destUri: Uri
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val analysisDir = File(run.artifactDirectoryPath)
            val refBmp = artifactStorage.loadReferenceBitmap(analysisDir)
            val cumBmp = artifactStorage.loadCumulativeOverlayBitmap(analysisDir)
            val html = buildHtmlReport(
                run = run,
                referenceBase64 = refBmp?.let { bitmapToBase64Png(it) },
                peakOverlayBase64 = peakOverlayBitmap?.let { bitmapToBase64Png(it) },
                cumulativeOverlayBase64 = cumBmp?.let { bitmapToBase64Png(it) }
            )
            refBmp?.recycle()
            cumBmp?.recycle()
            writeTextToUri(destUri, html)
        }
    }

    fun buildHtmlReport(
        run: AnalysisRunDetail,
        referenceBase64: String? = null,
        peakOverlayBase64: String? = null,
        cumulativeOverlayBase64: String? = null
    ): String {
        val maxFrameRows = run.frames.take(500)
        val rowsHtml = buildString {
            for (f in maxFrameRows) {
                val microVal = f.microMotion?.let { mm ->
                    val mag = mm.relativeMagnitudePx ?: mm.primaryShift.magnitudePx
                    val flag = if (mm.microMovementDetected) " *" else ""
                    String.format(java.util.Locale.US, "%.3f%s", mag, flag)
                } ?: "-"
                append(
                    "<tr><td>${f.frameIndex}</td><td>${escapeHtml(FormatUtils.formatTimestampMs(f.timestampMs))}</td>" +
                        "<td>${FormatUtils.formatPixelCount(f.changedPixels)}</td>" +
                        "<td>${FormatUtils.formatPercentage(f.changedPercentage)}</td>" +
                        "<td>${String.format(java.util.Locale.US, "%.2f", f.averageDifference)}</td>" +
                        "<td>${f.maxDifference}</td><td>${f.detectedRegionCount}</td><td>$microVal</td></tr>\n"
                )
            }
        }
        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <title>${escapeHtml(run.analysisName)} — Video Pixel Diff Report</title>
              <style>
                body { font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; background:#0f1419; color:#e6edf3; margin:0; padding:24px; }
                .container { max-width: 1080px; margin: 0 auto; }
                h1, h2 { color: #38bdf8; }
                .grid { display:grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap:12px; margin:16px 0; }
                .card { background:#18202b; border:1px solid #2b3648; border-radius:10px; padding:14px; }
                .label { font-size:12px; color:#94a3b8; text-transform:uppercase; }
                .value { font-size:20px; font-weight:700; margin-top:4px; font-variant-numeric: tabular-nums; }
                .images { display:grid; grid-template-columns: repeat(auto-fit, minmax(280px, 1fr)); gap:16px; margin:20px 0; }
                img { width:100%; border-radius:8px; border:1px solid #2b3648; background:#000; }
                table { width:100%; border-collapse:collapse; margin-top:16px; font-size:13px; }
                th, td { border-bottom:1px solid #2b3648; padding:8px 10px; text-align:left; }
                th { background:#18202b; color:#94a3b8; }
              </style>
            </head>
            <body>
              <div class="container">
                <h1>${escapeHtml(run.analysisName)}</h1>
                <p>Generated on ${escapeHtml(FormatUtils.formatDateTime(run.createdAtEpochMs))} &bull; Mode: ${if (run.settings.scanEveryFrame) "Exhaustive (Every Frame)" else "Sampled (${run.settings.samplingIntervalMs} ms)"}</p>
                <div class="grid">
                  <div class="card"><div class="label">Reference Video</div><div class="value" style="font-size:15px">${escapeHtml(run.referenceVideo.displayName)}</div><div>@ ${escapeHtml(FormatUtils.formatTimestampMs(run.referenceTimestampMs))}</div></div>
                  <div class="card"><div class="label">Comparison Video</div><div class="value" style="font-size:15px">${escapeHtml(run.comparisonVideo.displayName)}</div><div>${run.analysisWidth} &times; ${run.analysisHeight} px</div></div>
                  <div class="card"><div class="label">Cumulative Changed</div><div class="value">${FormatUtils.formatPercentage(run.summary.cumulativePercentage)}</div><div>${FormatUtils.formatPixelCount(run.summary.cumulativeChangedPixels)} / ${FormatUtils.formatPixelCount(run.summary.totalPixels)} px</div></div>
                  <div class="card"><div class="label">Frames Analyzed / Skipped</div><div class="value">${run.summary.framesAnalyzed} / ${run.summary.framesSkipped}</div><div>Threshold: D(x,y) &gt; ${run.settings.threshold}</div></div>
                </div>
                <h2>Visual Summary</h2>
                <div class="images">
                  ${referenceBase64?.let { "<div class='card'><div class='label'>Reference Baseline</div><img src='data:image/png;base64,$it' alt='Reference Frame'/></div>" } ?: ""}
                  ${peakOverlayBase64?.let { "<div class='card'><div class='label'>Peak Frame Overlay (${escapeHtml(FormatUtils.formatTimestampMs(run.summary.peakFrameTimestampMs))})</div><img src='data:image/png;base64,$it' alt='Peak Diff Overlay'/></div>" } ?: ""}
                  ${cumulativeOverlayBase64?.let { "<div class='card'><div class='label'>Cumulative Change Map</div><img src='data:image/png;base64,$it' alt='Cumulative Map'/></div>" } ?: ""}
                </div>
                <h2>Processing Configuration</h2>
                <div class="card">
                  Threshold: ${run.settings.threshold} (0&ndash;255) &bull;
                  Region Mode: ${escapeHtml(run.settings.regionMode.label)} &bull;
                  Peak Micro-Motion: ${String.format(java.util.Locale.US, "%.2f px", run.summary.peakMicroMotionPx)} &bull;
                  Brightness Normalization: ${run.settings.enableBrightnessNormalization} &bull;
                  Image Alignment: ${run.settings.enableImageAlignment} &bull;
                  Min Region Size: ${run.settings.minRegionSizePixels} px
                </div>
                <h2>Frame Results (${run.frames.size} total${if (run.frames.size > maxFrameRows.size) ", showing first ${maxFrameRows.size}" else ""})</h2>
                <table>
                  <thead><tr><th>Frame</th><th>Timestamp</th><th>Changed Px</th><th>Changed %</th><th>Avg Diff</th><th>Max Diff</th><th>Regions</th><th>Micro-Motion (px)</th></tr></thead>
                  <tbody>
                    $rowsHtml
                  </tbody>
                </table>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    /**
     * Encodes an annotated comparison MP4 video using Android MediaCodec (H.264) + MediaMuxer
     * showing Reference (left) and Color-Coded Diff Overlay (right) with live timestamp & cumulative HUD.
     */
    suspend fun exportAnnotatedVideoToUri(
        run: AnalysisRunDetail,
        destUri: Uri,
        isolateDiffOnly: Boolean = false,
        diffBufferPx: Int = 0,
        gainMultiplier: Int = 1,
        onlyChangedFrames: Boolean = false,
        onProgress: (Float) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.Default) {
        runCatching {
            val analysisDir = File(run.artifactDirectoryPath)
            val refBuffer = artifactStorage.loadReferenceBuffer(analysisDir)
                ?: throw IllegalStateException("Reference frame image is missing from cache.")
            val refBmp = refBuffer.toBitmap()

            // Side-by-side layout capped to clean even dimensions (e.g. 1280x420 or proportional)
            val singleW = refBuffer.width.coerceAtMost(640)
            val singleH = ((refBuffer.height.toFloat() / refBuffer.width.toFloat()) * singleW).toInt().coerceAtLeast(180)
            val hudHeight = 64
            val outW = makeEven((singleW * 2).coerceAtLeast(320))
            val outH = makeEven(singleH + hudHeight)

            val tempMp4 = File(context.cacheDir, "annotated_export_${run.id}_${System.currentTimeMillis()}.mp4")
            var encoder: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var inputSurface: android.view.Surface? = null

            try {
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, (outW * outH * 4).coerceIn(1_200_000, 6_000_000))
                    setInteger(MediaFormat.KEY_FRAME_RATE, 15)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                inputSurface = encoder.createInputSurface()
                encoder.start()

                muxer = MediaMuxer(tempMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                var trackIndex = -1
                var muxerStarted = false
                val bufferInfo = MediaCodec.BufferInfo()

                fun drainEncoder(endOfStream: Boolean) {
                    if (endOfStream) encoder.signalEndOfInputStream()
                    while (true) {
                        val outIdx = encoder.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000L else 0L)
                        when {
                            outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                if (!endOfStream) break
                            }
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                trackIndex = muxer.addTrack(encoder.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                            outIdx >= 0 -> {
                                val encodedData = encoder.getOutputBuffer(outIdx)
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                    bufferInfo.size = 0
                                }
                                if (bufferInfo.size > 0 && muxerStarted && encodedData != null) {
                                    encodedData.position(bufferInfo.offset)
                                    encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                    muxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                                }
                                encoder.releaseOutputBuffer(outIdx, false)
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    break
                                }
                            }
                        }
                    }
                }

                val pipeline = FrameComparisonPipeline(refBuffer, run.settings)
                val cumMap = CumulativeChangeMap(refBuffer.width, refBuffer.height)
                val overlayPixels = IntArray(refBuffer.totalPixels)
                val overlayBmp = Bitmap.createBitmap(refBuffer.width, refBuffer.height, Bitmap.Config.ARGB_8888)
                val bgPaint = Paint().apply { color = Color.rgb(15, 20, 25) }
                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = 24f
                }
                val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(0, 229, 255)
                    textSize = 22f
                }

                val framesToRender = if (onlyChangedFrames) {
                    run.frames.filter { it.changedPixels > 0 }
                } else {
                    run.frames
                }
                val totalCount = framesToRender.size.coerceAtLeast(1)
                val compUri = Uri.parse(run.comparisonVideo.uriString)
                val refRect = Rect(0, hudHeight, singleW, hudHeight + singleH)
                val overlayRect = Rect(singleW, hudHeight, singleW * 2, hudHeight + singleH)

                framesToRender.forEachIndexed { idx, frameStats ->
                    currentCoroutineContext().ensureActive()
                    val compBuf = artifactStorage.loadFrameComparisonSnapshot(analysisDir, frameStats.frameIndex)
                        ?: runCatching {
                            MediaCodecFrameDecoder.decodeSingleFrame(
                                context, compUri, frameStats.timestampMs, refBuffer.width, refBuffer.height
                            )
                        }.getOrNull()

                    if (compBuf != null) {
                        val processed = pipeline.processFrame(frameStats.frameIndex, frameStats.timestampMs, compBuf)
                        cumMap.accumulate(processed.diffResult.binaryMask, frameStats.timestampMs)
                        PixelDiffEngine.renderColorOverlayPixels(
                            comparisonPixels = processed.normalizedComparison.pixels,
                            rawDiffValues = processed.diffResult.rawDiffValues,
                            binaryMask = processed.diffResult.binaryMask,
                            gainMultiplier = gainMultiplier,
                            outPixels = overlayPixels,
                            width = refBuffer.width,
                            height = refBuffer.height,
                            isolateDiffOnly = isolateDiffOnly,
                            bufferPx = diffBufferPx
                        )
                        if (run.settings.regionMode != com.example.domain.model.AnalysisRegionMode.FULL_FRAME) {
                            RoiMaskHelper.drawSettingsShapeBorders(
                                pixels = overlayPixels,
                                width = refBuffer.width,
                                height = refBuffer.height,
                                settings = run.settings
                            )
                        }
                        overlayBmp.setPixels(overlayPixels, 0, refBuffer.width, 0, 0, refBuffer.width, refBuffer.height)

                        val canvas: Canvas = inputSurface.lockCanvas(null)
                        try {
                            canvas.drawRect(0f, 0f, outW.toFloat(), outH.toFloat(), bgPaint)
                            val isoSuffix = if (isolateDiffOnly) "  •  DIFF ONLY (+${diffBufferPx}px)" else ""
                            canvas.drawText(
                                "REF ${FormatUtils.formatTimestampMs(run.referenceTimestampMs)}  |  COMP ${FormatUtils.formatTimestampMs(frameStats.timestampMs)}$isoSuffix",
                                16f,
                                28f,
                                textPaint
                            )
                            canvas.drawText(
                                "Frame Changed: ${FormatUtils.formatPercentage(processed.stats.changedPercentage)}  •  Cumulative: ${FormatUtils.formatPercentage(cumMap.cumulativePercentage)}  •  Thr > ${run.settings.threshold}",
                                16f,
                                54f,
                                accentPaint
                            )
                            canvas.drawBitmap(refBmp, null, refRect, null)
                            canvas.drawBitmap(overlayBmp, null, overlayRect, null)
                        } finally {
                            inputSurface.unlockCanvasAndPost(canvas)
                        }
                        drainEncoder(false)
                    }
                    onProgress((idx + 1).toFloat() / totalCount.toFloat())
                }

                drainEncoder(true)
                overlayBmp.recycle()
            } finally {
                refBmp.recycle()
                runCatching { encoder?.stop() }
                runCatching { encoder?.release() }
                runCatching { inputSurface?.release() }
                runCatching { muxer?.stop() }
                runCatching { muxer?.release() }
            }

            // Copy finished temp MP4 to SAF destination URI
            val outStream = context.contentResolver.openOutputStream(destUri)
                ?: throw IllegalStateException("Could not open export video destination.")
            outStream.use { out ->
                FileInputStream(tempMp4).use { input ->
                    input.copyTo(out)
                }
            }
            tempMp4.delete()
            Unit
        }
    }

    private fun writeTextToUri(destUri: Uri, content: String) {
        val os = context.contentResolver.openOutputStream(destUri)
            ?: throw IllegalStateException("Could not open destination URI for writing.")
        os.use { stream ->
            OutputStreamWriter(stream, Charsets.UTF_8).use { writer ->
                writer.write(content)
            }
        }
    }

    private fun bitmapToBase64Png(bitmap: Bitmap): String {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 95, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun makeEven(v: Int): Int = if (v % 2 == 0) v else v + 1

    private fun escapeCsv(s: String): String {
        return if (s.contains(",") || s.contains("\"")) "\"${s.replace("\"", "\"\"")}\"" else s
    }

    private fun escapeHtml(s: String): String {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    }
}
