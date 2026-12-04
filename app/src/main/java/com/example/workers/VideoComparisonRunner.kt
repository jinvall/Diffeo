package com.example.workers

import android.content.Context
import android.net.Uri
import com.example.data.AnalysisRepository
import com.example.decoding.MediaCodecFrameDecoder
import com.example.decoding.VideoDecodeException
import com.example.domain.model.AnalysisProgress
import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.AnalysisStatus
import com.example.domain.model.ComparisonSettings
import com.example.domain.model.CumulativeChangeSummary
import com.example.domain.model.FrameDiffStats
import com.example.domain.model.VideoMetadata
import com.example.processing.CumulativeChangeMap
import com.example.processing.DimensionNormalizer
import com.example.processing.FrameComparisonPipeline
import com.example.processing.PixelBuffer
import com.example.storage.ArtifactStorage
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Orchestrates an incremental reference-to-video comparison run, saving bounded snapshots,
 * cumulative maps, and batched Room frame records while reporting real-time progress and ETA.
 */
class VideoComparisonRunner(
    private val context: Context,
    private val repository: AnalysisRepository,
    private val artifactStorage: ArtifactStorage
) {
    suspend fun execute(
        analysisId: Long,
        referenceVideo: VideoMetadata,
        comparisonVideo: VideoMetadata,
        referenceTimestampMs: Long,
        settings: ComparisonSettings,
        onProgress: suspend (AnalysisProgress) -> Unit = {}
    ): AnalysisStatus {
        val startWallMs = System.currentTimeMillis()
        val analysisDir = artifactStorage.getAnalysisDir(analysisId)
        AnalysisControlBus.resetFlags(analysisId)

        try {
            val existingRun = repository.getRunDetail(analysisId)
            val effectiveMaxDim = if (settings.regionMode != AnalysisRegionMode.FULL_FRAME && settings.useNativeResolutionForRoi) {
                maxOf(settings.maxAnalysisDimension, 1920)
            } else {
                settings.maxAnalysisDimension
            }
            val (targetWidth, targetHeight) = if (existingRun != null && existingRun.analysisWidth > 0 && existingRun.analysisHeight > 0) {
                existingRun.analysisWidth to existingRun.analysisHeight
            } else {
                DimensionNormalizer.computeTargetDimensions(
                    referenceVideo.width,
                    referenceVideo.height,
                    effectiveMaxDim
                )
            }

            // Load cached reference buffer if already decoded, or decode exact reference frame
            val refBuffer: PixelBuffer = artifactStorage.loadReferenceBuffer(analysisDir)
                ?: MediaCodecFrameDecoder.decodeSingleFrame(
                    context = context,
                    uri = Uri.parse(referenceVideo.uriString),
                    timestampMs = referenceTimestampMs,
                    targetWidth = targetWidth,
                    targetHeight = targetHeight
                ).also { buffer ->
                    val bmp = buffer.toBitmap()
                    artifactStorage.saveReferenceBitmap(analysisDir, bmp)
                    bmp.recycle()
                }

            val pipeline = FrameComparisonPipeline(refBuffer, settings)
            val evaluatedPixelCount = computeEvaluatedPixelCount(refBuffer.width, refBuffer.height, settings)
            val cumulativeMap = artifactStorage.loadCumulativeMap(analysisDir, evaluatedPixelCount)
                ?: CumulativeChangeMap(refBuffer.width, refBuffer.height, evaluatedPixelCount = evaluatedPixelCount)

            val existingFrames = existingRun?.frames ?: emptyList()
            val resumeStartMs = if (existingFrames.isNotEmpty()) {
                existingFrames.last().timestampMs + 1L
            } else 0L

            var framesAnalyzed = existingFrames.size
            var framesSkipped = existingRun?.summary?.framesSkipped ?: 0
            var peakTs = existingRun?.summary?.peakFrameTimestampMs ?: 0L
            var peakPct = existingRun?.summary?.peakFrameChangedPercentage ?: -1.0
            var peakMicroTs = existingRun?.summary?.peakMicroMotionTimestampMs ?: 0L
            var peakMicroPx = existingRun?.summary?.peakMicroMotionPx ?: 0f
            var microMotionFrameCount = existingRun?.summary?.microMovementFrameCount ?: 0
            var lastAlignmentMsg: String? = existingFrames.lastOrNull()?.alignmentResult?.diagnosticMessage

            val estimatedTotalFrames = computeEstimatedTotalFrames(comparisonVideo, settings)
            val batchBuffer = ArrayList<FrameDiffStats>(20)
            var savedSnapshotCount = existingFrames.count { it.hasSavedArtifacts }
            val maxSnapshotsToCache = 120

            repository.updateRunStatus(analysisId, AnalysisStatus.RUNNING)

            val (_, newlySkipped) = MediaCodecFrameDecoder.decodeFramesIncrementally(
                context = context,
                uri = Uri.parse(comparisonVideo.uriString),
                startTimestampMs = resumeStartMs,
                scanEveryFrame = settings.scanEveryFrame,
                samplingIntervalMs = settings.samplingIntervalMs,
                targetWidth = refBuffer.width,
                targetHeight = refBuffer.height,
                onPausedCheck = {
                    if (AnalysisControlBus.isCancelled(analysisId)) {
                        throw CancellationException("Cancelled by user")
                    }
                    AnalysisControlBus.awaitWhilePaused(analysisId) { paused ->
                        repository.updateRunStatus(
                            analysisId,
                            if (paused) AnalysisStatus.PAUSED else AnalysisStatus.RUNNING
                        )
                    }
                    if (AnalysisControlBus.isCancelled(analysisId)) {
                        throw CancellationException("Cancelled by user")
                    }
                },
                onFrameDecoded = { rawIndex, timestampMs, frameBuffer, skippedDelta ->
                    framesSkipped += skippedDelta
                    val artifacts = pipeline.processFrame(
                        frameIndex = rawIndex,
                        timestampMs = timestampMs,
                        rawComparisonFrame = frameBuffer
                    )
                    cumulativeMap.accumulate(artifacts.diffResult.binaryMask, timestampMs)

                    val frameMicroPx = artifacts.stats.microMotion?.let { mm ->
                        mm.relativeMagnitudePx ?: mm.primaryShift.magnitudePx
                    }
                    if (artifacts.stats.microMotion?.microMovementDetected == true) {
                        microMotionFrameCount++
                    }
                    if (frameMicroPx != null && frameMicroPx > peakMicroPx) {
                        peakMicroPx = frameMicroPx
                        peakMicroTs = timestampMs
                    }

                    // Decide whether to persist a compressed comparison snapshot on disk:
                    // Always store first frame, peak frames, micro-motion frames, and changed frames up to cap
                    var storedSnapshot = false
                    val isNotable = framesAnalyzed == 0 ||
                        artifacts.stats.changedPixels > 0 ||
                        artifacts.stats.changedPercentage > peakPct ||
                        artifacts.stats.microMotion?.microMovementDetected == true
                    if (isNotable && savedSnapshotCount < maxSnapshotsToCache) {
                        artifactStorage.saveFrameComparisonSnapshot(
                            analysisDir = analysisDir,
                            frameIndex = rawIndex,
                            comparisonBuffer = artifacts.normalizedComparison
                        )
                        savedSnapshotCount++
                        storedSnapshot = true
                    }

                    if (artifacts.stats.changedPercentage > peakPct) {
                        peakPct = artifacts.stats.changedPercentage
                        peakTs = timestampMs
                    }
                    lastAlignmentMsg = artifacts.stats.alignmentResult?.diagnosticMessage ?: lastAlignmentMsg

                    val frameRecord = artifacts.stats.copy(hasSavedArtifacts = storedSnapshot)
                    batchBuffer.add(frameRecord)
                    framesAnalyzed++

                    if (batchBuffer.size >= 15) {
                        repository.saveFrameBatch(analysisId, batchBuffer.toList())
                        batchBuffer.clear()
                        persistIncrementalSummary(
                            analysisId = analysisId,
                            analysisDir = analysisDir,
                            status = AnalysisStatus.RUNNING,
                            cumulativeMap = cumulativeMap,
                            refBuffer = refBuffer,
                            framesAnalyzed = framesAnalyzed,
                            framesSkipped = framesSkipped,
                            settings = settings,
                            peakTs = peakTs,
                            peakPct = peakPct.coerceAtLeast(0.0),
                            peakMicroTs = peakMicroTs,
                            peakMicroPx = peakMicroPx,
                            microMotionFrameCount = microMotionFrameCount,
                            startWallMs = startWallMs,
                            lastTsMs = timestampMs
                        )
                    }

                    val totalDur = comparisonVideo.durationMs.coerceAtLeast(1L)
                    val fraction = (timestampMs.toFloat() / totalDur.toFloat()).coerceIn(0f, 0.99f)
                    val elapsed = (System.currentTimeMillis() - startWallMs).coerceAtLeast(1L)
                    val etaMs = if (fraction > 0.03f) {
                        ((elapsed / fraction) - elapsed).toLong().coerceAtLeast(0L)
                    } else null

                    val progress = AnalysisProgress(
                        analysisId = analysisId,
                        status = if (AnalysisControlBus.isPaused(analysisId)) AnalysisStatus.PAUSED else AnalysisStatus.RUNNING,
                        currentFrameIndex = framesAnalyzed,
                        estimatedTotalFrames = estimatedTotalFrames,
                        currentTimestampMs = timestampMs,
                        totalDurationMs = totalDur,
                        progressFraction = fraction,
                        etaMs = etaMs,
                        framesAnalyzed = framesAnalyzed,
                        framesSkipped = framesSkipped,
                        cumulativeChangedPixels = cumulativeMap.cumulativeChangedPixels,
                        cumulativeChangedPercentage = cumulativeMap.cumulativePercentage,
                        latestMicroMotionPx = frameMicroPx,
                        lastAlignmentMessage = lastAlignmentMsg
                    )
                    AnalysisControlBus.publishProgress(progress)
                    onProgress(progress)
                }
            )
            framesSkipped += newlySkipped

            if (batchBuffer.isNotEmpty()) {
                repository.saveFrameBatch(analysisId, batchBuffer.toList())
                batchBuffer.clear()
            }

            val lastTs = repository.getRunDetail(analysisId)?.frames?.lastOrNull()?.timestampMs
                ?: comparisonVideo.durationMs
            val cumulativeRegions = cumulativeMap.detectCumulativeRegions(
                minRegionSizePixels = settings.minRegionSizePixels,
                sensitivity = settings.regionSensitivity
            )
            val summary = CumulativeChangeSummary(
                totalPixels = cumulativeMap.denominatorPixels,
                cumulativeChangedPixels = cumulativeMap.cumulativeChangedPixels,
                cumulativePercentage = cumulativeMap.cumulativePercentage,
                framesAnalyzed = framesAnalyzed,
                framesSkipped = framesSkipped,
                isExhaustive = settings.scanEveryFrame,
                peakFrameTimestampMs = peakTs,
                peakFrameChangedPercentage = peakPct.coerceAtLeast(0.0),
                peakMicroMotionTimestampMs = peakMicroTs,
                peakMicroMotionPx = peakMicroPx,
                microMovementFrameCount = microMotionFrameCount,
                cumulativeRegionCount = cumulativeRegions.size,
                cumulativeRegions = cumulativeRegions,
                processingDurationMs = System.currentTimeMillis() - startWallMs
            )

            artifactStorage.saveCumulativeMap(
                analysisDir = analysisDir,
                map = cumulativeMap,
                referencePixels = refBuffer.pixels,
                maxTimestampMs = lastTs.coerceAtLeast(1L),
                settings = settings
            )
            repository.updateRunStatus(
                analysisId = analysisId,
                status = AnalysisStatus.COMPLETED,
                summary = summary,
                errorMessage = null
            )

            AnalysisControlBus.publishProgress(
                AnalysisProgress(
                    analysisId = analysisId,
                    status = AnalysisStatus.COMPLETED,
                    currentFrameIndex = framesAnalyzed,
                    estimatedTotalFrames = framesAnalyzed.coerceAtLeast(1),
                    currentTimestampMs = comparisonVideo.durationMs,
                    totalDurationMs = comparisonVideo.durationMs,
                    progressFraction = 1f,
                    etaMs = 0L,
                    framesAnalyzed = framesAnalyzed,
                    framesSkipped = framesSkipped,
                    cumulativeChangedPixels = cumulativeMap.cumulativeChangedPixels,
                    cumulativeChangedPercentage = cumulativeMap.cumulativePercentage,
                    latestMicroMotionPx = peakMicroPx,
                    lastAlignmentMessage = lastAlignmentMsg
                )
            )
            return AnalysisStatus.COMPLETED
        } catch (e: CancellationException) {
            savePartialOnAbort(analysisId, analysisDir, AnalysisStatus.CANCELLED, null)
            return AnalysisStatus.CANCELLED
        } catch (e: VideoDecodeException) {
            savePartialOnAbort(analysisId, analysisDir, AnalysisStatus.FAILED, e.message)
            return AnalysisStatus.FAILED
        } catch (e: Exception) {
            savePartialOnAbort(
                analysisId,
                analysisDir,
                AnalysisStatus.FAILED,
                e.message ?: "Unexpected processing failure"
            )
            return AnalysisStatus.FAILED
        }
    }

    private suspend fun persistIncrementalSummary(
        analysisId: Long,
        analysisDir: File,
        status: AnalysisStatus,
        cumulativeMap: CumulativeChangeMap,
        refBuffer: PixelBuffer,
        framesAnalyzed: Int,
        framesSkipped: Int,
        settings: ComparisonSettings,
        peakTs: Long,
        peakPct: Double,
        peakMicroTs: Long,
        peakMicroPx: Float,
        microMotionFrameCount: Int,
        startWallMs: Long,
        lastTsMs: Long
    ) {
        artifactStorage.saveCumulativeMap(
            analysisDir = analysisDir,
            map = cumulativeMap,
            referencePixels = refBuffer.pixels,
            maxTimestampMs = lastTsMs.coerceAtLeast(1L),
            settings = settings
        )
        val summary = CumulativeChangeSummary(
            totalPixels = cumulativeMap.denominatorPixels,
            cumulativeChangedPixels = cumulativeMap.cumulativeChangedPixels,
            cumulativePercentage = cumulativeMap.cumulativePercentage,
            framesAnalyzed = framesAnalyzed,
            framesSkipped = framesSkipped,
            isExhaustive = settings.scanEveryFrame,
            peakFrameTimestampMs = peakTs,
            peakFrameChangedPercentage = peakPct,
            peakMicroMotionTimestampMs = peakMicroTs,
            peakMicroMotionPx = peakMicroPx,
            microMovementFrameCount = microMotionFrameCount,
            cumulativeRegionCount = 0,
            processingDurationMs = System.currentTimeMillis() - startWallMs
        )
        repository.updateRunStatus(analysisId, status, summary, null)
    }

    private suspend fun savePartialOnAbort(
        analysisId: Long,
        analysisDir: File,
        status: AnalysisStatus,
        errorMessage: String?
    ) {
        val run = repository.getRunDetail(analysisId)
        val evalPx = run?.let { computeEvaluatedPixelCount(it.analysisWidth, it.analysisHeight, it.settings) } ?: 1
        val map = artifactStorage.loadCumulativeMap(analysisDir, evalPx)
        val ref = artifactStorage.loadReferenceBuffer(analysisDir)
        if (map != null && ref != null) {
            val lastTs = run?.frames?.lastOrNull()?.timestampMs ?: 1L
            artifactStorage.saveCumulativeMap(analysisDir, map, ref.pixels, lastTs, run?.settings)
        }
        val currentSummary = run?.summary?.copy(
            cumulativeChangedPixels = map?.cumulativeChangedPixels ?: run.summary.cumulativeChangedPixels,
            cumulativePercentage = map?.cumulativePercentage ?: run.summary.cumulativePercentage,
            framesAnalyzed = run.frames.size
        )
        repository.updateRunStatus(analysisId, status, currentSummary, errorMessage)
        AnalysisControlBus.publishProgress(
            AnalysisProgress(
                analysisId = analysisId,
                status = status,
                framesAnalyzed = run?.frames?.size ?: 0,
                framesSkipped = run?.summary?.framesSkipped ?: 0,
                cumulativeChangedPixels = map?.cumulativeChangedPixels ?: 0,
                cumulativeChangedPercentage = map?.cumulativePercentage ?: 0.0,
                errorMessage = errorMessage
            )
        )
    }

    private fun computeEvaluatedPixelCount(w: Int, h: Int, settings: ComparisonSettings): Int {
        if (w <= 0 || h <= 0) return 1
        return when (settings.regionMode) {
            AnalysisRegionMode.FULL_FRAME -> w * h
            AnalysisRegionMode.SINGLE_ROI -> settings.primaryRoi.toPixelBounds(w, h).pixelCount
            AnalysisRegionMode.DUAL_JOINT_ROI -> (
                settings.primaryRoi.toPixelBounds(w, h).pixelCount +
                    settings.secondaryRoi.toPixelBounds(w, h).pixelCount
                ).coerceAtMost(w * h)
        }
    }

    private fun computeEstimatedTotalFrames(
        comparisonVideo: VideoMetadata,
        settings: ComparisonSettings
    ): Int {
        val durMs = comparisonVideo.durationMs.coerceAtLeast(1L)
        return if (settings.scanEveryFrame) {
            ((durMs / 1000.0) * comparisonVideo.frameRate.coerceAtLeast(1f)).toInt().coerceAtLeast(1)
        } else {
            (durMs / settings.samplingIntervalMs.coerceAtLeast(1L)).toInt().coerceAtLeast(1)
        }
    }
}
