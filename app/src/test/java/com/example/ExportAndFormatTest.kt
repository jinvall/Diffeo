package com.example

import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.AnalysisRunDetail
import com.example.domain.model.AnalysisStatus
import com.example.domain.model.ComparisonSettings
import com.example.domain.model.CumulativeChangeSummary
import com.example.domain.model.FrameDiffStats
import com.example.domain.model.MicroMotionStats
import com.example.domain.model.SubPixelShift
import com.example.domain.model.VideoMetadata
import com.example.reporting.ExportEngine
import com.example.storage.ArtifactStorage
import com.example.utils.FormatUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.test.core.app.ApplicationProvider
import android.content.Context

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExportAndFormatTest {

    @Test
    fun `timestamp parser handles seconds, mm_ss_mmm, hh_mm_ss, and ms`() {
        assertEquals(4250L, FormatUtils.parseTimestampInputMs("4.25"))
        assertEquals(65500L, FormatUtils.parseTimestampInputMs("01:05.5"))
        assertEquals(3661000L, FormatUtils.parseTimestampInputMs("1:01:01"))
        assertEquals(750L, FormatUtils.parseTimestampInputMs("750ms"))
        assertNull(FormatUtils.parseTimestampInputMs(""))
        assertNull(FormatUtils.parseTimestampInputMs("-5"))
    }

    @Test
    fun `csv json and html export builders include required metadata micro-motion and frame stats`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = ExportEngine(context, ArtifactStorage(context))

        val run = AnalysisRunDetail(
            id = 42L,
            analysisName = "Camera Gate Test",
            createdAtEpochMs = 1_700_000_000_000L,
            status = AnalysisStatus.COMPLETED,
            referenceVideo = VideoMetadata(
                uriString = "content://ref",
                displayName = "ref_cam.mp4",
                durationMs = 10_000L,
                width = 640,
                height = 360,
                frameRate = 30f,
                codec = "H.264",
                mimeType = "video/avc",
                fileSizeBytes = 1024_000L,
                isSupported = true
            ),
            comparisonVideo = VideoMetadata(
                uriString = "content://comp",
                displayName = "comp_cam.mp4",
                durationMs = 20_000L,
                width = 640,
                height = 360,
                frameRate = 30f,
                codec = "H.264",
                mimeType = "video/avc",
                fileSizeBytes = 2048_000L,
                isSupported = true
            ),
            referenceTimestampMs = 1250L,
            analysisWidth = 640,
            analysisHeight = 360,
            settings = ComparisonSettings(
                useSingleVideoSource = true,
                threshold = 30,
                scanEveryFrame = false,
                samplingIntervalMs = 500L,
                regionMode = AnalysisRegionMode.DUAL_JOINT_ROI,
                primaryRoi = com.example.domain.model.NormalizedRect(0.15f, 0.2f, 0.45f, 0.8f, com.example.domain.model.RoiShapeType.ELLIPSE),
                microMotionThresholdPx = 0.25f
            ),
            summary = CumulativeChangeSummary(
                totalPixels = 640 * 360,
                cumulativeChangedPixels = 1200,
                cumulativePercentage = 0.5208,
                framesAnalyzed = 2,
                framesSkipped = 10,
                isExhaustive = false,
                peakFrameTimestampMs = 2000L,
                peakFrameChangedPercentage = 0.45,
                peakMicroMotionTimestampMs = 2000L,
                peakMicroMotionPx = 0.42f,
                microMovementFrameCount = 1,
                cumulativeRegionCount = 1
            ),
            frames = listOf(
                FrameDiffStats(
                    frameIndex = 0,
                    timestampMs = 0L,
                    changedPixels = 100,
                    totalPixels = 230400,
                    changedPercentage = 0.0434,
                    averageDifference = 0.8,
                    maxDifference = 80,
                    detectedRegionCount = 1
                ),
                FrameDiffStats(
                    frameIndex = 15,
                    timestampMs = 2000L,
                    changedPixels = 1037,
                    totalPixels = 230400,
                    changedPercentage = 0.45,
                    averageDifference = 3.2,
                    maxDifference = 190,
                    detectedRegionCount = 2,
                    microMotion = MicroMotionStats(
                        regionMode = AnalysisRegionMode.DUAL_JOINT_ROI,
                        primaryShift = SubPixelShift(0.10f, 0.05f, 0.11f, 0.96f, true),
                        secondaryShift = SubPixelShift(0.52f, 0.05f, 0.52f, 0.95f, true),
                        relativeShiftDx = 0.42f,
                        relativeShiftDy = 0.00f,
                        relativeMagnitudePx = 0.42f,
                        microMovementDetected = true
                    )
                )
            ),
            artifactDirectoryPath = ""
        )

        val csv = engine.buildCsvContent(run)
        assertTrue(csv.contains("# Reference Video,ref_cam.mp4"))
        assertTrue(csv.contains("# Comparison Video,comp_cam.mp4"))
        assertTrue(csv.contains("# Threshold,30"))
        assertTrue(csv.contains("# Single Video Source,true"))
        assertTrue(csv.contains("# Region Mode,Joint (A vs B)"))
        assertTrue(csv.contains("# Region Shape,Circle / Oval"))
        assertTrue(csv.contains("relative_joint_mag_px,micro_movement_detected"))
        assertTrue(csv.contains("# Frames Analyzed,2"))
        assertTrue(csv.contains("# Frames Skipped,10"))
        assertTrue(csv.contains("15,2000,"))
        assertTrue(csv.contains("0.420,true"))

        val jsonStr = engine.buildJsonContent(run)
        assertTrue(jsonStr.contains("\"analysisName\": \"Camera Gate Test\""))
        assertTrue(jsonStr.contains("\"threshold\": 30"))
        assertTrue(jsonStr.contains("\"cumulativeChangedPixels\": 1200"))
        assertTrue(jsonStr.contains("\"relativeMagnitudePx\": 0.42"))

        val htmlStr = engine.buildHtmlReport(run)
        assertTrue(htmlStr.contains("<!DOCTYPE html>"))
        assertTrue(htmlStr.contains("Camera Gate Test"))
        assertTrue(htmlStr.contains("ref_cam.mp4"))
        assertTrue(htmlStr.contains("comp_cam.mp4"))
        assertTrue(htmlStr.contains("00:02.000"))
        assertTrue(htmlStr.contains("Peak Micro-Motion: 0.42 px"))
        assertTrue(htmlStr.contains("Micro-Motion (px)"))
    }
}
