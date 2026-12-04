package com.example.processing

import com.example.alignment.ImageAligner
import com.example.domain.model.AlignmentResult
import com.example.domain.model.ComparisonSettings
import com.example.domain.model.FrameDiffStats

data class ProcessedFrameArtifacts(
    val stats: FrameDiffStats,
    val normalizedComparison: PixelBuffer,
    val diffResult: PixelDiffResult
)

/**
 * Reusable single-frame pipeline that normalizes dimensions, optionally aligns and normalizes
 * brightness, computes raw pixel differences + threshold mask + regions, and reuses buffers.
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

        // 2. Optional image alignment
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

        // 4. Calculate absolute pixel differences & threshold mask
        val diffResult = PixelDiffEngine.compare(
            reference = referenceBuffer,
            comparison = preparedFrame,
            threshold = settings.threshold,
            reuseRawDiff = rawDiffBuffer,
            reuseBinaryMask = binaryMaskBuffer
        )

        // 5. Region detection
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
            hasSavedArtifacts = false
        )

        return ProcessedFrameArtifacts(
            stats = stats,
            normalizedComparison = preparedFrame,
            diffResult = diffResult
        )
    }
}
