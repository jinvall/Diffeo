package com.example.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class VideoMetadata(
    val uriString: String,
    val displayName: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val frameRate: Float,
    val codec: String,
    val mimeType: String,
    val fileSizeBytes: Long,
    val isSupported: Boolean,
    val supportError: String? = null
)

@Serializable
data class ComparisonSettings(
    val threshold: Int = 25,
    val scanEveryFrame: Boolean = true,
    val samplingIntervalMs: Long = 500L,
    val enableBrightnessNormalization: Boolean = false,
    val enableImageAlignment: Boolean = false,
    val minRegionSizePixels: Int = 25,
    val regionSensitivity: Float = 0.5f,
    val maxAnalysisDimension: Int = 960
) {
    fun clamped(): ComparisonSettings = copy(
        threshold = threshold.coerceIn(0, 255),
        samplingIntervalMs = samplingIntervalMs.coerceIn(50L, 10_000L),
        minRegionSizePixels = minRegionSizePixels.coerceIn(1, 50_000),
        regionSensitivity = regionSensitivity.coerceIn(0f, 1f),
        maxAnalysisDimension = maxAnalysisDimension.coerceIn(240, 3840)
    )
}

@Serializable
data class AlignmentResult(
    val attempted: Boolean,
    val success: Boolean,
    val dx: Int = 0,
    val dy: Int = 0,
    val confidence: Float = 0f,
    val diagnosticMessage: String = ""
)

@Serializable
data class ChangedRegion(
    val id: Int,
    val minX: Int,
    val minY: Int,
    val maxX: Int,
    val maxY: Int,
    val pixelCount: Int,
    val firstDetectedTimestampMs: Long
)

@Serializable
data class FrameDiffStats(
    val frameIndex: Int,
    val timestampMs: Long,
    val changedPixels: Int,
    val totalPixels: Int,
    val changedPercentage: Double,
    val averageDifference: Double,
    val maxDifference: Int,
    val detectedRegionCount: Int,
    val detectedRegions: List<ChangedRegion> = emptyList(),
    val alignmentResult: AlignmentResult? = null,
    val hasSavedArtifacts: Boolean = false
)

@Serializable
data class CumulativeChangeSummary(
    val totalPixels: Int,
    val cumulativeChangedPixels: Int,
    val cumulativePercentage: Double,
    val framesAnalyzed: Int,
    val framesSkipped: Int,
    val isExhaustive: Boolean,
    val peakFrameTimestampMs: Long,
    val peakFrameChangedPercentage: Double,
    val cumulativeRegionCount: Int,
    val cumulativeRegions: List<ChangedRegion> = emptyList(),
    val processingDurationMs: Long = 0L
)

@Serializable
enum class AnalysisStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    COMPLETED,
    CANCELLED,
    FAILED
}

@Serializable
data class AnalysisProgress(
    val analysisId: Long,
    val status: AnalysisStatus,
    val currentFrameIndex: Int = 0,
    val estimatedTotalFrames: Int = 0,
    val currentTimestampMs: Long = 0L,
    val totalDurationMs: Long = 0L,
    val progressFraction: Float = 0f,
    val etaMs: Long? = null,
    val framesAnalyzed: Int = 0,
    val framesSkipped: Int = 0,
    val cumulativeChangedPixels: Int = 0,
    val cumulativeChangedPercentage: Double = 0.0,
    val lastAlignmentMessage: String? = null,
    val errorMessage: String? = null
)

@Serializable
data class ExportLocationRecord(
    val format: String,
    val fileName: String,
    val uriString: String,
    val exportedAtEpochMs: Long
)

@Serializable
data class AnalysisRunDetail(
    val id: Long,
    val analysisName: String,
    val createdAtEpochMs: Long,
    val status: AnalysisStatus,
    val referenceVideo: VideoMetadata,
    val comparisonVideo: VideoMetadata,
    val referenceTimestampMs: Long,
    val analysisWidth: Int,
    val analysisHeight: Int,
    val settings: ComparisonSettings,
    val summary: CumulativeChangeSummary,
    val frames: List<FrameDiffStats>,
    val artifactDirectoryPath: String,
    val exports: List<ExportLocationRecord> = emptyList(),
    val errorMessage: String? = null
)
