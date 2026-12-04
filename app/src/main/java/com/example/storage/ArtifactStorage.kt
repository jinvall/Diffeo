package com.example.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.ComparisonSettings
import com.example.processing.CumulativeChangeMap
import com.example.processing.PixelBuffer
import com.example.processing.PixelDiffEngine
import java.io.File
import java.io.FileOutputStream

/**
 * Manages bounded app-private disk artifacts for each analysis run:
 * - reference.png
 * - cumulative_map.bin (GZIP compressed mask + first-detection timestamps)
 * - cumulative_overlay.png
 * - cumulative_mask.png
 * - Optional cached per-frame snapshots (comparison/diff/mask/overlay) for key frames
 */
class ArtifactStorage(private val context: Context) {

    fun getAnalysisDir(analysisId: Long): File {
        val dir = File(context.filesDir, "analyses/$analysisId")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun saveReferenceBitmap(analysisDir: File, bitmap: Bitmap) {
        savePng(File(analysisDir, "reference.png"), bitmap)
    }

    fun loadReferenceBuffer(analysisDir: File): PixelBuffer? {
        val file = File(analysisDir, "reference.png")
        if (!file.exists()) return null
        val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return null
        val buf = PixelBuffer.fromBitmap(bmp)
        bmp.recycle()
        return buf
    }

    fun loadReferenceBitmap(analysisDir: File): Bitmap? {
        val file = File(analysisDir, "reference.png")
        return if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
    }

    fun saveCumulativeMap(
        analysisDir: File,
        map: CumulativeChangeMap,
        referencePixels: IntArray,
        maxTimestampMs: Long,
        settings: ComparisonSettings? = null
    ) {
        val binFile = File(analysisDir, "cumulative_map.bin")
        binFile.writeBytes(map.toCompressedBytes())

        val maskBmp = PixelBuffer(map.width, map.height, map.renderCumulativeBinaryPixels()).toBitmap()
        savePng(File(analysisDir, "cumulative_mask.png"), maskBmp)
        maskBmp.recycle()

        val overlayPixels = map.renderCumulativeOverlayPixels(referencePixels, maxTimestampMs)
        if (settings != null && settings.regionMode != AnalysisRegionMode.FULL_FRAME) {
            PixelDiffEngine.drawRoiBorders(
                pixels = overlayPixels,
                width = map.width,
                height = map.height,
                primaryRoi = settings.primaryRoi.toPixelBounds(map.width, map.height),
                secondaryRoi = if (settings.regionMode == AnalysisRegionMode.DUAL_JOINT_ROI) {
                    settings.secondaryRoi.toPixelBounds(map.width, map.height)
                } else null
            )
        }
        val overlayBmp = PixelBuffer(
            map.width,
            map.height,
            overlayPixels
        ).toBitmap()
        savePng(File(analysisDir, "cumulative_overlay.png"), overlayBmp)
        overlayBmp.recycle()
    }

    fun loadCumulativeMap(analysisDir: File, evaluatedPixelCount: Int = -1): CumulativeChangeMap? {
        val binFile = File(analysisDir, "cumulative_map.bin")
        if (!binFile.exists()) return null
        return runCatching {
            val loaded = CumulativeChangeMap.fromCompressedBytes(binFile.readBytes())
            if (evaluatedPixelCount > 0) {
                CumulativeChangeMap(
                    loaded.width,
                    loaded.height,
                    loaded.cumulativeMask,
                    loaded.firstDetectionTimestampMs,
                    evaluatedPixelCount
                )
            } else {
                loaded
            }
        }.getOrNull()
    }

    fun loadCumulativeOverlayBitmap(analysisDir: File): Bitmap? {
        val file = File(analysisDir, "cumulative_overlay.png")
        return if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
    }

    fun loadCumulativeMaskBitmap(analysisDir: File): Bitmap? {
        val file = File(analysisDir, "cumulative_mask.png")
        return if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
    }

    fun saveFrameComparisonSnapshot(
        analysisDir: File,
        frameIndex: Int,
        comparisonBuffer: PixelBuffer
    ) {
        val framesDir = File(analysisDir, "frames")
        if (!framesDir.exists()) framesDir.mkdirs()
        val bmp = comparisonBuffer.toBitmap()
        FileOutputStream(File(framesDir, "comp_$frameIndex.jpg")).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
        }
        bmp.recycle()
    }

    fun loadFrameComparisonSnapshot(analysisDir: File, frameIndex: Int): PixelBuffer? {
        val file = File(analysisDir, "frames/comp_$frameIndex.jpg")
        if (!file.exists()) return null
        val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return null
        val buf = PixelBuffer.fromBitmap(bmp)
        bmp.recycle()
        return buf
    }

    fun deleteAnalysisArtifacts(analysisId: Long) {
        val dir = File(context.filesDir, "analyses/$analysisId")
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    private fun savePng(target: File, bitmap: Bitmap) {
        FileOutputStream(target).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }
}
