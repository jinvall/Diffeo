package com.example

import android.content.Context
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.example.data.AnalysisRepository
import com.example.data.local.AnalysisDatabase
import com.example.decoding.MediaCodecFrameDecoder
import com.example.decoding.VideoDecodeException
import com.example.decoding.VideoMetadataExtractor
import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.AnalysisStatus
import com.example.domain.model.ComparisonSettings
import com.example.domain.model.FrameDiffStats
import com.example.domain.model.MicroMotionStats
import com.example.domain.model.SubPixelShift
import com.example.domain.model.VideoMetadata
import com.example.storage.ArtifactStorage
import com.example.workers.AnalysisControlBus
import com.example.workers.VideoComparisonWorker
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `read app name from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Video Pixel Diff", appName)
    }

    @Test
    fun `ui navigation across workspace inspector history and settings works`() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("select_reference_video_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_list")
            .performScrollToNode(hasTestTag("select_comparison_video_button"))
        composeTestRule.onNodeWithTag("select_comparison_video_button").assertIsDisplayed()
        // Toggle Single Video Scan mode and confirm switch works cleanly
        composeTestRule.onNodeWithTag("workspace_list")
            .performScrollToNode(hasTestTag("source_mode_single_chip"))
        composeTestRule.onNodeWithTag("source_mode_single_chip").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("source_mode_dual_chip").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_list")
            .performScrollToNode(hasTestTag("roi_mode_dual_joint_roi"))
        composeTestRule.onNodeWithTag("roi_mode_dual_joint_roi").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_list")
            .performScrollToNode(hasTestTag("micro_motion_threshold_slider"))
        composeTestRule.onNodeWithTag("micro_motion_threshold_slider").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_list")
            .performScrollToNode(hasTestTag("start_comparison_button"))
        composeTestRule.onNodeWithTag("start_comparison_button").assertIsDisplayed()

        composeTestRule.onNodeWithTag("nav_inspector").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("nav_history").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("nav_settings").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("reset_settings_button").assertIsDisplayed()
    }

    @Test
    fun `unsupported video file returns graceful metadata error`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bogusFile = File(context.cacheDir, "corrupt_video.mp4").apply {
            writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03, 0x04))
        }
        val meta = VideoMetadataExtractor.extract(context, Uri.fromFile(bogusFile))
        assertFalse(meta.isSupported)
        assertNotNull(meta.supportError)
        bogusFile.delete()
    }

    @Test
    fun `decoder failure throws VideoDecodeException on invalid source`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val invalidFile = File(context.cacheDir, "missing_not_real.mp4")
        var thrown = false
        try {
            MediaCodecFrameDecoder.decodeSingleFrame(context, Uri.fromFile(invalidFile), 0L)
        } catch (e: VideoDecodeException) {
            thrown = true
        }
        assertTrue(thrown)
    }

    @Test
    fun `room persistence and worker cancellation behave cleanly`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AnalysisDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = ArtifactStorage(context)
        val repo = AnalysisRepository(db.analysisDao(), storage)

        val dummyMeta = VideoMetadata(
            uriString = "file:///nonexistent.mp4",
            displayName = "sample.mp4",
            durationMs = 5000L,
            width = 320,
            height = 240,
            frameRate = 30f,
            codec = "H.264",
            mimeType = "video/avc",
            fileSizeBytes = 1000L,
            isSupported = true
        )

        val id = repo.createInitialRun(
            analysisName = "Test Run",
            referenceVideo = dummyMeta,
            comparisonVideo = dummyMeta,
            referenceTimestampMs = 0L,
            analysisWidth = 320,
            analysisHeight = 240,
            settings = ComparisonSettings()
        )
        repo.saveFrameBatch(
            id,
            listOf(
                FrameDiffStats(
                    frameIndex = 0,
                    timestampMs = 0L,
                    changedPixels = 12,
                    totalPixels = 76800,
                    changedPercentage = 0.015,
                    averageDifference = 0.2,
                    maxDifference = 40,
                    detectedRegionCount = 1,
                    microMotion = MicroMotionStats(
                        regionMode = AnalysisRegionMode.DUAL_JOINT_ROI,
                        primaryShift = SubPixelShift(0.05f, 0.02f, 0.05f, 0.98f, true),
                        secondaryShift = SubPixelShift(0.35f, 0.02f, 0.35f, 0.97f, true),
                        relativeShiftDx = 0.30f,
                        relativeShiftDy = 0.00f,
                        relativeMagnitudePx = 0.30f,
                        microMovementDetected = true
                    )
                )
            )
        )
        val loaded = repo.getRunDetail(id)
        assertNotNull(loaded)
        assertEquals(1, loaded!!.frames.size)
        assertEquals(12, loaded.frames[0].changedPixels)
        assertEquals(true, loaded.frames[0].microMotion?.microMovementDetected)
        assertEquals(0.30f, loaded.frames[0].microMotion?.relativeMagnitudePx ?: 0f, 1e-4f)

        // Worker with missing analysisId fails gracefully
        val badWorker = TestListenableWorkerBuilder<VideoComparisonWorker>(context)
            .setInputData(workDataOf(VideoComparisonWorker.KEY_ANALYSIS_ID to -1L))
            .build()
        val workerRes = badWorker.doWork()
        assertEquals(ListenableWorker.Result.failure()::class.java, workerRes::class.java)

        // ControlBus cancellation flag check
        AnalysisControlBus.requestCancel(id)
        assertTrue(AnalysisControlBus.isCancelled(id))
        AnalysisControlBus.resetFlags(id)
        assertFalse(AnalysisControlBus.isCancelled(id))

        repo.deleteRun(id)
        assertEquals(null, repo.getRunDetail(id))
        db.close()
    }

    @Test
    fun `results playback and diff-only buffer controls trigger callbacks`() {
        val dummyMeta = VideoMetadata(
            uriString = "file:///sample.mp4",
            displayName = "sample.mp4",
            durationMs = 2000L,
            width = 320,
            height = 180,
            frameRate = 30f,
            codec = "H.264",
            mimeType = "video/avc",
            fileSizeBytes = 1024L,
            isSupported = true
        )
        val frames = listOf(
            FrameDiffStats(0, 0L, changedPixels = 0, totalPixels = 57600, changedPercentage = 0.0, averageDifference = 0.0, maxDifference = 0, detectedRegionCount = 0),
            FrameDiffStats(1, 500L, changedPixels = 120, totalPixels = 57600, changedPercentage = 0.21, averageDifference = 3.2, maxDifference = 80, detectedRegionCount = 1)
        )
        val run = com.example.domain.model.AnalysisRunDetail(
            id = 42L,
            analysisName = "Joint Diff Test",
            createdAtEpochMs = 1_700_000_000_000L,
            status = AnalysisStatus.COMPLETED,
            referenceVideo = dummyMeta,
            comparisonVideo = dummyMeta,
            referenceTimestampMs = 0L,
            analysisWidth = 320,
            analysisHeight = 180,
            settings = ComparisonSettings(useSingleVideoSource = true),
            summary = com.example.domain.model.CumulativeChangeSummary(
                totalPixels = 57600,
                cumulativeChangedPixels = 120,
                cumulativePercentage = 0.21,
                framesAnalyzed = 2,
                framesSkipped = 0,
                isExhaustive = true,
                peakFrameTimestampMs = 500L,
                peakFrameChangedPercentage = 0.21,
                cumulativeRegionCount = 1
            ),
            frames = frames,
            artifactDirectoryPath = "/tmp"
        )

        var isolateToggled = false
        var changedOnlyToggled = false
        var playToggled = false
        var selectedBuffer = -1

        composeTestRule.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                com.example.ui.theme.VideoPixelDiffTheme {
                    com.example.ui.screens.ResultsScreen(
                        state = com.example.ui.InspectorUiState(
                            selectedRunId = run.id,
                            runDetail = run,
                            selectedFrame = frames[1],
                            isolateDiffPixelsOnly = false,
                            diffDisplayBufferPx = 6
                        ),
                        activeProgress = null,
                        onSelectViewMode = {},
                        onSelectFrame = {},
                        onToggleChangedOnly = { changedOnlyToggled = true },
                        onToggleMicroMotionOnly = {},
                        onSetDiffGainMultiplier = {},
                        onToggleCumulativeBinaryMask = {},
                        onToggleIsolateDiffOnly = { isolateToggled = true },
                        onSetDiffDisplayBufferPx = { selectedBuffer = it },
                        onToggleFramePlayback = { playToggled = true },
                        onStepFrame = {},
                        onSetPlaybackFps = {},
                        onPause = {},
                        onResume = {},
                        onCancel = {},
                        onExportPng = { _, _, _, _ -> },
                        onExportCsv = { _, _ -> },
                        onExportJson = { _, _ -> },
                        onExportHtml = { _, _ -> },
                        onExportVideo = { _, _ -> },
                        onDismissFeedback = {}
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("results_list")
            .performScrollToNode(hasTestTag("diff_playback_controls_card"))
        composeTestRule.onNodeWithTag("diff_playback_controls_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("play_pause_diff_button").performClick()
        composeTestRule.onNodeWithTag("isolate_diff_pixels_chip").performClick()
        composeTestRule.onNodeWithTag("playback_changed_frames_chip").performClick()
        composeTestRule.onNodeWithTag("diff_buffer_preset_12px").performClick()
        composeTestRule.waitForIdle()

        assertTrue(playToggled)
        assertTrue(isolateToggled)
        assertTrue(changedOnlyToggled)
        assertEquals(12, selectedBuffer)
    }
}
