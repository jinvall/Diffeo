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
enum class AnalysisRegionMode(val label: String) {
    FULL_FRAME("Full Frame"),
    SINGLE_ROI("Selected Region"),
    DUAL_JOINT_ROI("Joint (A vs B)")
}

@Serializable
enum class RoiShapeType(val label: String) {
    RECTANGLE("Crop / Box"),
    ELLIPSE("Circle / Oval"),
    POLYGON_ROPE("Freehand Rope")
}

@Serializable
data class NormalizedPoint(
    val x: Float,
    val y: Float
)

@Serializable
data class NormalizedRect(
    val left: Float = 0.2f,
    val top: Float = 0.2f,
    val right: Float = 0.8f,
    val bottom: Float = 0.8f,
    val shapeType: RoiShapeType = RoiShapeType.RECTANGLE,
    val polygonPoints: List<NormalizedPoint> = emptyList()
) {
    fun clamped(minSize: Float = 0.06f): NormalizedRect {
        val clampedPts = if (polygonPoints.isNotEmpty()) {
            polygonPoints.map { NormalizedPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
        } else {
            emptyList()
        }
        val l = left.coerceIn(0f, 1f - minSize)
        val t = top.coerceIn(0f, 1f - minSize)
        val r = right.coerceIn(l + minSize, 1f)
        val b = bottom.coerceIn(t + minSize, 1f)
        return NormalizedRect(l, t, r, b, shapeType, clampedPts)
    }

    fun toPixelBounds(width: Int, height: Int): PixelBounds {
        val norm = clamped()
        val x0 = (norm.left * width).toInt().coerceIn(0, (width - 2).coerceAtLeast(0))
        val y0 = (norm.top * height).toInt().coerceIn(0, (height - 2).coerceAtLeast(0))
        val x1 = (norm.right * width).toInt().coerceIn(x0 + 2, width)
        val y1 = (norm.bottom * height).toInt().coerceIn(y0 + 2, height)
        return PixelBounds(x0, y0, x1, y1)
    }

    fun containsNormalized(nx: Float, ny: Float): Boolean {
        if (nx < left || nx > right || ny < top || ny > bottom) return false
        return when (shapeType) {
            RoiShapeType.RECTANGLE -> true
            RoiShapeType.ELLIPSE -> {
                val rx = ((right - left) * 0.5f).coerceAtLeast(1e-4f)
                val ry = ((bottom - top) * 0.5f).coerceAtLeast(1e-4f)
                val cx = (left + right) * 0.5f
                val cy = (top + bottom) * 0.5f
                val dx = (nx - cx) / rx
                val dy = (ny - cy) / ry
                (dx * dx + dy * dy) <= 1.0f
            }
            RoiShapeType.POLYGON_ROPE -> {
                if (polygonPoints.size < 3) return true
                var inside = false
                var j = polygonPoints.lastIndex
                for (i in polygonPoints.indices) {
                    val pi = polygonPoints[i]
                    val pj = polygonPoints[j]
                    val crossesY = (pi.y > ny) != (pj.y > ny)
                    if (crossesY) {
                        val intersectX = pj.x + (ny - pj.y) * (pi.x - pj.x) / ((pi.y - pj.y).takeIf { it != 0f } ?: 1e-6f)
                        if (nx < intersectX) inside = !inside
                    }
                    j = i
                }
                inside
            }
        }
    }

    companion object {
        fun fromPolygon(points: List<NormalizedPoint>, minSize: Float = 0.06f): NormalizedRect {
            if (points.size < 3) {
                return NormalizedRect(shapeType = RoiShapeType.POLYGON_ROPE).clamped(minSize)
            }
            val cleaned = points.map { NormalizedPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
            val minX = cleaned.minOf { it.x }
            val maxX = cleaned.maxOf { it.x }
            val minY = cleaned.minOf { it.y }
            val maxY = cleaned.maxOf { it.y }
            return NormalizedRect(
                left = minX,
                top = minY,
                right = maxOf(maxX, minX + minSize).coerceAtMost(1f),
                bottom = maxOf(maxY, minY + minSize).coerceAtMost(1f),
                shapeType = RoiShapeType.POLYGON_ROPE,
                polygonPoints = cleaned
            ).clamped(minSize)
        }
    }
}

@Serializable
data class PixelBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val pixelCount: Int get() = width * height

    fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
}

@Serializable
data class SubPixelShift(
    val dx: Float = 0f,
    val dy: Float = 0f,
    val magnitudePx: Float = 0f,
    val confidence: Float = 0f,
    val success: Boolean = true,
    val diagnostic: String = ""
)

@Serializable
data class MicroMotionStats(
    val regionMode: AnalysisRegionMode,
    val primaryShift: SubPixelShift,
    val secondaryShift: SubPixelShift? = null,
    val relativeShiftDx: Float? = null,
    val relativeShiftDy: Float? = null,
    val relativeMagnitudePx: Float? = null,
    val microMovementDetected: Boolean = false
)

@Serializable
data class ComparisonSettings(
    val useSingleVideoSource: Boolean = false,
    val threshold: Int = 25,
    val scanEveryFrame: Boolean = true,
    val samplingIntervalMs: Long = 500L,
    val enableBrightnessNormalization: Boolean = false,
    val enableImageAlignment: Boolean = false,
    val minRegionSizePixels: Int = 25,
    val regionSensitivity: Float = 0.5f,
    val maxAnalysisDimension: Int = 960,
    val regionMode: AnalysisRegionMode = AnalysisRegionMode.FULL_FRAME,
    val primaryRoi: NormalizedRect = NormalizedRect(0.20f, 0.25f, 0.48f, 0.75f),
    val secondaryRoi: NormalizedRect = NormalizedRect(0.52f, 0.25f, 0.80f, 0.75f),
    val enableSubPixelTracking: Boolean = true,
    val microMotionThresholdPx: Float = 0.25f,
    val useNativeResolutionForRoi: Boolean = true,
    val isolateDiffPixelsOnly: Boolean = false,
    val diffDisplayBufferPx: Int = 6
) {
    fun clamped(): ComparisonSettings = copy(
        threshold = threshold.coerceIn(0, 255),
        samplingIntervalMs = samplingIntervalMs.coerceIn(50L, 10_000L),
        minRegionSizePixels = minRegionSizePixels.coerceIn(1, 50_000),
        regionSensitivity = regionSensitivity.coerceIn(0f, 1f),
        maxAnalysisDimension = maxAnalysisDimension.coerceIn(240, 3840),
        primaryRoi = primaryRoi.clamped(),
        secondaryRoi = secondaryRoi.clamped(),
        microMotionThresholdPx = microMotionThresholdPx.coerceIn(0.05f, 5.0f),
        diffDisplayBufferPx = diffDisplayBufferPx.coerceIn(0, 40)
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
    val microMotion: MicroMotionStats? = null,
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
    val peakMicroMotionTimestampMs: Long = 0L,
    val peakMicroMotionPx: Float = 0f,
    val microMovementFrameCount: Int = 0,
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
    val latestMicroMotionPx: Float? = null,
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
