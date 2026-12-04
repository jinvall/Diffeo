package com.example.data

import android.content.Context
import com.example.data.local.AnalysisDao
import com.example.data.local.AnalysisDatabase
import com.example.data.local.AnalysisRunEntity
import com.example.data.local.ExportRecordEntity
import com.example.data.local.FrameResultEntity
import com.example.domain.model.AlignmentResult
import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.AnalysisRunDetail
import com.example.domain.model.AnalysisStatus
import com.example.domain.model.ChangedRegion
import com.example.domain.model.ComparisonSettings
import com.example.domain.model.CumulativeChangeSummary
import com.example.domain.model.ExportLocationRecord
import com.example.domain.model.FrameDiffStats
import com.example.domain.model.MicroMotionStats
import com.example.domain.model.VideoMetadata
import com.example.storage.ArtifactStorage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class AnalysisRepository(
    private val dao: AnalysisDao,
    private val artifactStorage: ArtifactStorage
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun observeAllRuns(): Flow<List<AnalysisRunDetail>> =
        dao.observeAllRuns().map { list ->
            list.map { entity -> entityToDomain(entity, emptyList(), emptyList()) }
        }

    fun observeRunDetail(analysisId: Long): Flow<AnalysisRunDetail?> =
        combine(
            dao.observeRunById(analysisId),
            dao.observeFramesForRun(analysisId),
            dao.observeExportsForRun(analysisId)
        ) { runEntity, frameEntities, exportEntities ->
            runEntity?.let {
                entityToDomain(
                    it,
                    frameEntities.map(::frameEntityToDomain),
                    exportEntities.map(::exportEntityToDomain)
                )
            }
        }

    suspend fun getRunDetail(analysisId: Long): AnalysisRunDetail? {
        val runEntity = dao.getRunById(analysisId) ?: return null
        val frames = dao.getFramesForRun(analysisId).map(::frameEntityToDomain)
        val exports = dao.getExportsForRun(analysisId).map(::exportEntityToDomain)
        return entityToDomain(runEntity, frames, exports)
    }

    suspend fun createInitialRun(
        analysisName: String,
        referenceVideo: VideoMetadata,
        comparisonVideo: VideoMetadata,
        referenceTimestampMs: Long,
        analysisWidth: Int,
        analysisHeight: Int,
        settings: ComparisonSettings
    ): Long {
        val evaluatedPixels = when (settings.regionMode) {
            AnalysisRegionMode.FULL_FRAME -> analysisWidth * analysisHeight
            AnalysisRegionMode.SINGLE_ROI -> settings.primaryRoi.toPixelBounds(analysisWidth, analysisHeight).pixelCount
            AnalysisRegionMode.DUAL_JOINT_ROI -> (
                settings.primaryRoi.toPixelBounds(analysisWidth, analysisHeight).pixelCount +
                    settings.secondaryRoi.toPixelBounds(analysisWidth, analysisHeight).pixelCount
                ).coerceAtMost(analysisWidth * analysisHeight)
        }
        val emptySummary = CumulativeChangeSummary(
            totalPixels = evaluatedPixels,
            cumulativeChangedPixels = 0,
            cumulativePercentage = 0.0,
            framesAnalyzed = 0,
            framesSkipped = 0,
            isExhaustive = settings.scanEveryFrame,
            peakFrameTimestampMs = 0L,
            peakFrameChangedPercentage = 0.0,
            cumulativeRegionCount = 0
        )
        val entity = AnalysisRunEntity(
            analysisName = analysisName,
            createdAtEpochMs = System.currentTimeMillis(),
            status = AnalysisStatus.QUEUED.name,
            referenceVideoJson = json.encodeToString(referenceVideo),
            comparisonVideoJson = json.encodeToString(comparisonVideo),
            referenceTimestampMs = referenceTimestampMs,
            analysisWidth = analysisWidth,
            analysisHeight = analysisHeight,
            settingsJson = json.encodeToString(settings),
            summaryJson = json.encodeToString(emptySummary),
            artifactDirectoryPath = ""
        )
        val id = dao.insertRun(entity)
        val dir = artifactStorage.getAnalysisDir(id)
        dao.insertRun(entity.copy(id = id, artifactDirectoryPath = dir.absolutePath))
        return id
    }

    suspend fun updateRunStatus(
        analysisId: Long,
        status: AnalysisStatus,
        summary: CumulativeChangeSummary? = null,
        errorMessage: String? = null
    ) {
        if (summary != null) {
            dao.updateRunStatusAndSummary(
                analysisId = analysisId,
                status = status.name,
                summaryJson = json.encodeToString(summary),
                errorMessage = errorMessage
            )
        } else {
            dao.updateRunStatus(
                analysisId = analysisId,
                status = status.name,
                errorMessage = errorMessage
            )
        }
    }

    suspend fun saveFrameBatch(analysisId: Long, frames: List<FrameDiffStats>) {
        if (frames.isEmpty()) return
        dao.insertFrameResults(
            frames.map { frame ->
                FrameResultEntity(
                    analysisId = analysisId,
                    frameIndex = frame.frameIndex,
                    timestampMs = frame.timestampMs,
                    changedPixels = frame.changedPixels,
                    totalPixels = frame.totalPixels,
                    changedPercentage = frame.changedPercentage,
                    averageDifference = frame.averageDifference,
                    maxDifference = frame.maxDifference,
                    detectedRegionCount = frame.detectedRegionCount,
                    detectedRegionsJson = json.encodeToString(frame.detectedRegions),
                    alignmentResultJson = frame.alignmentResult?.let { json.encodeToString(it) },
                    microMotionJson = frame.microMotion?.let { json.encodeToString(it) },
                    hasSavedArtifacts = frame.hasSavedArtifacts
                )
            }
        )
    }

    suspend fun recordExport(
        analysisId: Long,
        format: String,
        fileName: String,
        uriString: String
    ) {
        dao.insertExportRecord(
            ExportRecordEntity(
                analysisId = analysisId,
                format = format,
                fileName = fileName,
                uriString = uriString,
                exportedAtEpochMs = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteRun(analysisId: Long) {
        dao.deleteRunById(analysisId)
        artifactStorage.deleteAnalysisArtifacts(analysisId)
    }

    private fun entityToDomain(
        entity: AnalysisRunEntity,
        frames: List<FrameDiffStats>,
        exports: List<ExportLocationRecord>
    ): AnalysisRunDetail {
        val status = runCatching { AnalysisStatus.valueOf(entity.status) }.getOrDefault(AnalysisStatus.FAILED)
        return AnalysisRunDetail(
            id = entity.id,
            analysisName = entity.analysisName,
            createdAtEpochMs = entity.createdAtEpochMs,
            status = status,
            referenceVideo = json.decodeFromString(entity.referenceVideoJson),
            comparisonVideo = json.decodeFromString(entity.comparisonVideoJson),
            referenceTimestampMs = entity.referenceTimestampMs,
            analysisWidth = entity.analysisWidth,
            analysisHeight = entity.analysisHeight,
            settings = json.decodeFromString(entity.settingsJson),
            summary = json.decodeFromString(entity.summaryJson),
            frames = frames,
            artifactDirectoryPath = entity.artifactDirectoryPath,
            exports = exports,
            errorMessage = entity.errorMessage
        )
    }

    private fun frameEntityToDomain(entity: FrameResultEntity): FrameDiffStats {
        val regions: List<ChangedRegion> = runCatching {
            json.decodeFromString<List<ChangedRegion>>(entity.detectedRegionsJson)
        }.getOrDefault(emptyList())
        val alignment: AlignmentResult? = entity.alignmentResultJson?.let {
            runCatching { json.decodeFromString<AlignmentResult>(it) }.getOrNull()
        }
        val microMotion: MicroMotionStats? = entity.microMotionJson?.let {
            runCatching { json.decodeFromString<MicroMotionStats>(it) }.getOrNull()
        }
        return FrameDiffStats(
            frameIndex = entity.frameIndex,
            timestampMs = entity.timestampMs,
            changedPixels = entity.changedPixels,
            totalPixels = entity.totalPixels,
            changedPercentage = entity.changedPercentage,
            averageDifference = entity.averageDifference,
            maxDifference = entity.maxDifference,
            detectedRegionCount = entity.detectedRegionCount,
            detectedRegions = regions,
            alignmentResult = alignment,
            microMotion = microMotion,
            hasSavedArtifacts = entity.hasSavedArtifacts
        )
    }

    private fun exportEntityToDomain(entity: ExportRecordEntity): ExportLocationRecord {
        return ExportLocationRecord(
            format = entity.format,
            fileName = entity.fileName,
            uriString = entity.uriString,
            exportedAtEpochMs = entity.exportedAtEpochMs
        )
    }

    companion object {
        fun create(context: Context): AnalysisRepository {
            val db = AnalysisDatabase.getInstance(context)
            return AnalysisRepository(db.analysisDao(), ArtifactStorage(context))
        }
    }
}
