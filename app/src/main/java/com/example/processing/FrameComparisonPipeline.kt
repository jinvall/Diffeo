package com.example.processing

import com.example.alignment.ImageAligner
import com.example.alignment.MicroMotionAnalyzer
import com.example.domain.model.AlignmentResult
import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.ComparisonSettings
import com.example.domain.model.FrameDiffStats
import com.example.domain.model.PixelBounds

data class ProcessedFrameArtifacts(
    val stats: FrameDiffStats,
    val normalizedComparison: PixelBuffer,
    val diffResult: PixelDiffResult
)

/**
 * Reusable single-frame pipeline that normalizes dimensions, optionally aligns and normalizes
 * brightness, measures sub-pixel ROI micro-movement, computes raw pixel differences + threshold mask,
 * and detects connected regions.
 */
class FrameComparisonPipeline(
    private val referenceBuffer: PixelBuffer,
    private val settings: ComparisonSettings
) {
    private val width = referenceBuffer.width
    private val height = referenceBuffer.height
    private val totalPixels = width * height

    private val resizeBuffer = IntArray(totalPixels)
    private val alignedBuffer = IntArray(totalPixels)
    private val brightnessBuffer = IntArray(totalPixels)
    private val rawDiffBuffer = ByteArray(totalPixels)
    private val binaryMaskBuffer = ByteArray(totalPixels)
    private val regionDetector = RegionDetector(width, height)

    private val combinedRoiMask: BooleanArray? = RoiMaskHelper.buildCombinedMask(settings, width, height)

    val activeRegions: List<PixelBounds>? = when (settings.regionMode) {
        AnalysisRegionMode.FULL_FRAME -> null
        AnalysisRegionMode.SINGLE_ROI -> listOf(settings.primaryRoi.toPixelBounds(width, height))
        AnalysisRegionMode.DUAL_JOINT_ROI -> listOf(
            settings.primaryRoi.toPixelBounds(width, height),
            settings.secondaryRoi.toPixelBounds(width, height)
        )
    }

    fun processFrame(
        frameIndex: Int,
        timestampMs: Long,
        rawComparisonFrame: PixelBuffer
    ): ProcessedFrameArtifacts {
        // 1. Normalize dimensions to match reference (never modifying reference)
        val dimNormalized = DimensionNormalizer.normalizeToMatch(
            source = rawComparisonFrame,
            targetWidth = width,
            targetHeight = height,
            reusePixels = resizeBuffer
        )

        // 2. Optional full-frame image alignment (if enabled)
        var alignmentResult: AlignmentResult? = null
        val alignedFrame = if (settings.enableImageAlignment) {
            val (aligned, res) = ImageAligner.alignComparisonToReference(
                reference = referenceBuffer,
                comparison = dimNormalized,
                reusePixels = alignedBuffer
            )
            alignmentResult = res
            aligned
        } else {
            dimNormalized
        }

        // 3. Optional brightness normalization
        val preparedFrame = if (settings.enableBrightnessNormalization) {
            BrightnessNormalizer.normalizeBrightness(
                reference = referenceBuffer,
                comparison = alignedFrame,
                reusePixels = brightnessBuffer
            )
        } else {
            alignedFrame
        }

        // 4. Sub-pixel ROI micro-movement measurement (measured before pixel thresholding)
        val microMotion = MicroMotionAnalyzer.analyze(
            reference = referenceBuffer,
            comparison = preparedFrame,
            settings = settings
        )

        // 5. Calculate absolute pixel differences & threshold mask (scoped to ROI shape when selected)
        val diffResult = PixelDiffEngine.compare(
            reference = referenceBuffer,
            comparison = preparedFrame,
            threshold = settings.threshold,
            activeRegions = activeRegions,
            roiMask = combinedRoiMask,
            reuseRawDiff = rawDiffBuffer,
            reuseBinaryMask = binaryMaskBuffer
        )

        // 6. Region detection
        val regions = if (diffResult.changedPixels > 0) {
            regionDetector.detectRegions(
                binaryMask = diffResult.binaryMask,
                width = width,
                height = height,
                minRegionSizePixels = settings.minRegionSizePixels,
                sensitivity = settings.regionSensitivity,
                timestampMs = timestampMs
            )
        } else {
            emptyList()
        }

        val stats = FrameDiffStats(
            frameIndex = frameIndex,
            timestampMs = timestampMs,
            changedPixels = diffResult.changedPixels,
            totalPixels = diffResult.totalPixels,
            changedPercentage = diffResult.changedPercentage,
            averageDifference = diffResult.averageDifference,
            maxDifference = diffResult.maxDifference,
            detectedRegionCount = regions.size,
            detectedRegions = regions,
            alignmentResult = alignmentResult,
            microMotion = microMotion,
            hasSavedArtifacts = false
        )

        return ProcessedFrameArtifacts(
            stats = stats,
            normalizedComparison = preparedFrame,
            diffResult = diffResult
        )
    }
}
