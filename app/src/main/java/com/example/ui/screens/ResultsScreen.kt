package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.AnalysisProgress
import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.AnalysisStatus
import com.example.domain.model.FrameDiffStats
import com.example.domain.model.MicroMotionStats
import com.example.ui.InspectionViewMode
import com.example.ui.InspectorUiState
import com.example.ui.components.ZoomableImageViewport
import com.example.ui.theme.SuccessGreen
import com.example.utils.FormatUtils

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ResultsScreen(
    state: InspectorUiState,
    activeProgress: AnalysisProgress?,
    onSelectViewMode: (InspectionViewMode) -> Unit,
    onSelectFrame: (FrameDiffStats) -> Unit,
    onToggleChangedOnly: () -> Unit,
    onToggleMicroMotionOnly: () -> Unit,
    onSetDiffGainMultiplier: (Int) -> Unit,
    onToggleCumulativeBinaryMask: () -> Unit,
    onToggleIsolateDiffOnly: () -> Unit = {},
    onSetDiffDisplayBufferPx: (Int) -> Unit = {},
    onToggleFramePlayback: () -> Unit = {},
    onStepFrame: (Int) -> Unit = {},
    onSetPlaybackFps: (Float) -> Unit = {},
    onPause: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onCancel: (Long) -> Unit,
    onExportPng: (formatLabel: String, bitmap: android.graphics.Bitmap?, uri: Uri, fileName: String) -> Unit,
    onExportCsv: (uri: Uri, fileName: String) -> Unit,
    onExportJson: (uri: Uri, fileName: String) -> Unit,
    onExportHtml: (uri: Uri, fileName: String) -> Unit,
    onExportVideo: (uri: Uri, fileName: String) -> Unit,
    onDismissFeedback: () -> Unit,
    modifier: Modifier = Modifier
) {
    val run = state.runDetail
    if (run == null) {
        Box(
            modifier = modifier.fillMaxSize().padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.widthIn(max = 420.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Layers,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(stringResource(R.string.empty_results_title), style = MaterialTheme.typography.headlineSmall)
                Text(
                    stringResource(R.string.empty_results_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    var showExportSheet by remember { mutableStateOf(false) }

    val baseFilePrefix = remember(run.id, run.analysisName) {
        run.analysisName.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "pixel_diff_${run.id}" }
    }

    val diffPngLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        uri?.let { onExportPng("Difference Image", state.absDiffBitmap, it, "${baseFilePrefix}_abs_diff.png") }
    }
    val maskPngLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        uri?.let { onExportPng("Binary Mask", state.binaryMaskBitmap, it, "${baseFilePrefix}_mask.png") }
    }
    val overlayPngLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        uri?.let { onExportPng("Color Overlay", state.colorOverlayBitmap, it, "${baseFilePrefix}_overlay.png") }
    }
    val cumulativePngLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val bmp = if (state.showCumulativeBinaryMask) state.cumulativeMaskBitmap else state.cumulativeOverlayBitmap
        uri?.let { onExportPng("Cumulative Map", bmp, it, "${baseFilePrefix}_cumulative.png") }
    }
    val videoMp4Launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        uri?.let { onExportVideo(it, "${baseFilePrefix}_annotated.mp4") }
    }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri?.let { onExportCsv(it, "${baseFilePrefix}_stats.csv") }
    }
    val jsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let { onExportJson(it, "${baseFilePrefix}_results.json") }
    }
    val htmlLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        uri?.let { onExportHtml(it, "${baseFilePrefix}_report.html") }
    }

    val displayedFrames = remember(run.frames, state.showChangedFramesOnly, state.showMicroMotionOnly) {
        run.frames.filter { frame ->
            val passChanged = !state.showChangedFramesOnly || frame.changedPixels > 0
            val passMicro = !state.showMicroMotionOnly || (frame.microMotion?.microMovementDetected == true)
            passChanged && passMicro
        }
    }

    val activeBitmap = when (state.viewMode) {
        InspectionViewMode.REFERENCE -> state.referenceBitmap
        InspectionViewMode.COMPARISON -> state.comparisonBitmap
        InspectionViewMode.ABSOLUTE_DIFF -> state.absDiffBitmap
        InspectionViewMode.BINARY_MASK -> state.binaryMaskBitmap
        InspectionViewMode.COLOR_OVERLAY -> state.colorOverlayBitmap
        InspectionViewMode.CUMULATIVE_MAP ->
            if (state.showCumulativeBinaryMask) state.cumulativeMaskBitmap else state.cumulativeOverlayBitmap
    }

    val aspect = if (run.analysisWidth > 0 && run.analysisHeight > 0) {
        (run.analysisWidth.toFloat() / run.analysisHeight.toFloat()).coerceIn(0.65f, 2.2f)
    } else 16f / 9f

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp)
                .testTag("results_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header + Export Button
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = run.analysisName,
                            style = MaterialTheme.typography.headlineSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val srcLabel = if (run.settings.useSingleVideoSource) "Single Video" else "Two Videos"
                        val shapeInfo = if (run.settings.regionMode != AnalysisRegionMode.FULL_FRAME) " (${run.settings.primaryRoi.shapeType.label})" else ""
                        Text(
                            text = "$srcLabel • ${run.settings.regionMode.label}$shapeInfo • ${if (run.settings.scanEveryFrame) "Exhaustive" else "Sampled"} • Thr > ${run.settings.threshold} • ${run.analysisWidth}×${run.analysisHeight}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FilledTonalButton(
                        onClick = { showExportSheet = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("open_export_sheet_button")
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Export")
                    }
                }
            }

            if (activeProgress != null && activeProgress.analysisId == run.id &&
                (activeProgress.status == AnalysisStatus.RUNNING || activeProgress.status == AnalysisStatus.PAUSED)
            ) {
                item {
                    ActiveProgressCard(
                        progress = activeProgress,
                        isExhaustive = run.settings.scanEveryFrame,
                        onPause = { onPause(run.id) },
                        onResume = { onResume(run.id) },
                        onCancel = { onCancel(run.id) },
                        onInspect = {}
                    )
                }
            }

            if (state.exportFeedback != null || state.isExporting) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (state.isExporting) {
                                Text("Exporting output...", style = MaterialTheme.typography.labelLarge)
                                LinearProgressIndicator(
                                    progress = { state.exportProgress.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else if (state.exportFeedback != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = state.exportFeedback,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedButton(onClick = onDismissFeedback) { Text("OK") }
                                }
                            }
                        }
                    }
                }
            }

            // View Mode Selector Chips (A..E + Cumulative Map)
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    InspectionViewMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.viewMode == mode,
                            onClick = { onSelectViewMode(mode) },
                            label = { Text(mode.label) },
                            modifier = Modifier.testTag("view_mode_${mode.name.lowercase()}")
                        )
                    }
                }
            }

            // Visual Diff Gain Controls for faint micro-movements
            if (state.viewMode == InspectionViewMode.ABSOLUTE_DIFF || state.viewMode == InspectionViewMode.COLOR_OVERLAY) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Visual Gain:",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        listOf(1, 4, 8).forEach { gain ->
                            FilterChip(
                                selected = state.diffGainMultiplier == gain,
                                onClick = { onSetDiffGainMultiplier(gain) },
                                label = { Text("${gain}x") },
                                modifier = Modifier.testTag("diff_gain_${gain}x_chip")
                            )
                        }
                    }
                }
            }

            // Pinch-to-Zoom & Pan Viewport
            item {
                ZoomableImageViewport(
                    bitmap = activeBitmap,
                    contentDescription = "${state.viewMode.label} image view",
                    badgeLabel = if (state.viewMode == InspectionViewMode.CUMULATIVE_MAP) {
                        val isoTag = if (state.isolateDiffPixelsOnly) " • DIFF ONLY (+${state.diffDisplayBufferPx}px)" else ""
                        "CUMULATIVE MAP (${FormatUtils.formatPercentage(run.summary.cumulativePercentage)})$isoTag"
                    } else {
                        val ts = state.selectedFrame?.timestampMs ?: run.referenceTimestampMs
                        val isoTag = if (state.isolateDiffPixelsOnly) " • DIFF ONLY (+${state.diffDisplayBufferPx}px)" else ""
                        "${state.viewMode.label.uppercase()} @ ${FormatUtils.formatTimestampMs(ts)}$isoTag"
                    },
                    resetKey = run.id,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspect)
                )
            }

            // Diff Playback & Pixel Isolation Controls
            if (run.frames.isNotEmpty()) {
                item {
                    DiffPlaybackControlCard(
                        state = state,
                        displayedFrames = displayedFrames,
                        onTogglePlay = onToggleFramePlayback,
                        onStepFrame = onStepFrame,
                        onSelectFrame = onSelectFrame,
                        onSetPlaybackFps = onSetPlaybackFps,
                        onToggleIsolateDiffOnly = onToggleIsolateDiffOnly,
                        onToggleChangedOnly = onToggleChangedOnly,
                        onSetBufferPx = onSetDiffDisplayBufferPx
                    )
                }
            }

            if (state.frameLoadNotice != null) {
                item {
                    Text(
                        text = state.frameLoadNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
            }

            // Cumulative Map Controls & Regions
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "CUMULATIVE CHANGE MAP",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            val peakFrame = run.frames.maxByOrNull { it.changedPercentage }
                            if (peakFrame != null) {
                                AssistChip(
                                    onClick = { onSelectFrame(peakFrame) },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.TrendingUp, contentDescription = null) },
                                    label = { Text("Peak @ ${FormatUtils.formatTimestampMs(peakFrame.timestampMs)}") }
                                )
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatPill("Cumulative Changed", "${FormatUtils.formatPixelCount(run.summary.cumulativeChangedPixels)} px")
                            StatPill("Cumulative %", FormatUtils.formatPercentage(run.summary.cumulativePercentage))
                            StatPill("Analyzed / Skipped", "${run.summary.framesAnalyzed} / ${run.summary.framesSkipped}")
                            StatPill("Cumulative Regions", "${run.summary.cumulativeRegionCount}")
                            if (run.summary.microMovementFrameCount > 0 || run.summary.peakMicroMotionPx > 0f) {
                                StatPill("Peak Micro-Motion", String.format(java.util.Locale.US, "%.2f px", run.summary.peakMicroMotionPx))
                                StatPill("Micro-Motion Frames", "${run.summary.microMovementFrameCount}")
                            }
                        }

                        if (state.viewMode == InspectionViewMode.CUMULATIVE_MAP) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Show Binary Cumulative Mask (instead of Heatmap)", style = MaterialTheme.typography.bodySmall)
                                Switch(
                                    checked = state.showCumulativeBinaryMask,
                                    onCheckedChange = { onToggleCumulativeBinaryMask() }
                                )
                            }

                            if (run.summary.cumulativeRegions.isNotEmpty()) {
                                Text(
                                    text = "First-Detection Timestamps by Cumulative Region:",
                                    style = MaterialTheme.typography.labelMedium
                                )
                                run.summary.cumulativeRegions.take(8).forEach { reg ->
                                    Text(
                                        text = "Region #${reg.id}: ${reg.pixelCount} px • Box (${reg.minX},${reg.minY})–(${reg.maxX},${reg.maxY}) • First seen @ ${FormatUtils.formatTimestampMs(reg.firstDetectedTimestampMs)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Sub-Pixel & Joint Micro-Motion Telemetry Card
            state.selectedFrame?.microMotion?.let { micro ->
                item {
                    val peakMicroFrame = run.frames.firstOrNull {
                        it.timestampMs == run.summary.peakMicroMotionTimestampMs && run.summary.peakMicroMotionPx > 0f
                    }
                    MicroMotionTelemetryCard(
                        micro = micro,
                        thresholdPx = run.settings.microMotionThresholdPx,
                        peakTimestampMs = if (run.summary.peakMicroMotionPx > 0f) run.summary.peakMicroMotionTimestampMs else null,
                        peakMicroPx = run.summary.peakMicroMotionPx,
                        onJumpToPeakMicro = peakMicroFrame?.let { f -> { onSelectFrame(f) } }
                    )
                }
            }

            // Current Selected Frame Statistics
            if (state.selectedFrame != null) {
                val frame = state.selectedFrame
                item {
                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "FRAME #${frame.frameIndex} @ ${FormatUtils.formatTimestampMs(frame.timestampMs)}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                StatPill("Changed Pixels", FormatUtils.formatPixelCount(frame.changedPixels))
                                StatPill("Evaluated Pixels", FormatUtils.formatPixelCount(frame.totalPixels))
                                StatPill("% Changed", FormatUtils.formatPercentage(frame.changedPercentage))
                                StatPill("Avg Diff", String.format(java.util.Locale.US, "%.2f", frame.averageDifference))
                                StatPill("Max Diff", "${frame.maxDifference}")
                                StatPill("Regions", "${frame.detectedRegionCount}")
                            }
                            frame.alignmentResult?.let { align ->
                                Text(
                                    text = "Alignment: ${align.diagnosticMessage}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (align.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                    }
                }
            }

            // Timestamped Frame Results List Header
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "TIMESTAMPED FRAMES (${displayedFrames.size})",
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = state.showChangedFramesOnly,
                            onClick = onToggleChangedOnly,
                            leadingIcon = { Icon(Icons.Filled.FilterList, contentDescription = null) },
                            label = { Text("Changed Only") },
                            modifier = Modifier.testTag("changed_only_filter_chip")
                        )
                        if (run.settings.enableSubPixelTracking) {
                            FilterChip(
                                selected = state.showMicroMotionOnly,
                                onClick = onToggleMicroMotionOnly,
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.TrendingUp, contentDescription = null) },
                                label = { Text("Micro-Motion") },
                                modifier = Modifier.testTag("micro_motion_filter_chip")
                            )
                        }
                    }
                }
            }

            items(displayedFrames, key = { it.frameIndex }) { frame ->
                val isSelected = state.selectedFrame?.frameIndex == frame.frameIndex
                val micro = frame.microMotion
                val microMag = micro?.relativeMagnitudePx ?: micro?.primaryShift?.magnitudePx
                Surface(
                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    tonalElevation = if (isSelected) 4.dp else 1.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectFrame(frame) }
                        .testTag("frame_row_${frame.frameIndex}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${FormatUtils.formatTimestampMs(frame.timestampMs)}  (Frame ${frame.frameIndex})",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${FormatUtils.formatPixelCount(frame.changedPixels)} px changed • Avg ${String.format(java.util.Locale.US, "%.1f", frame.averageDifference)} • Max ${frame.maxDifference} • ${frame.detectedRegionCount} regions",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (micro != null && microMag != null) {
                                Text(
                                    text = buildString {
                                        append(if (micro.regionMode == AnalysisRegionMode.DUAL_JOINT_ROI) "Joint slip: " else "Shift: ")
                                        append(String.format(java.util.Locale.US, "%.2f px", microMag))
                                        if (micro.microMovementDetected) append(" • MICRO-MOTION")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (micro.microMovementDetected) MaterialTheme.colorScheme.secondary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Surface(
                            color = if (frame.changedPixels > 0 || micro?.microMovementDetected == true) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = FormatUtils.formatPercentage(frame.changedPercentage),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (frame.changedPixels > 0 || micro?.microMovementDetected == true) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (showExportSheet) {
        ModalBottomSheet(onDismissRequest = { showExportSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Export Results via Storage Access Framework", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Choose any destination folder. Original source videos are never modified.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                ExportActionRow("Difference Image (PNG)", Icons.Filled.Layers) {
                    showExportSheet = false
                    diffPngLauncher.launch("${baseFilePrefix}_abs_diff.png")
                }
                ExportActionRow("Binary Threshold Mask (PNG)", Icons.Filled.Layers) {
                    showExportSheet = false
                    maskPngLauncher.launch("${baseFilePrefix}_mask.png")
                }
                ExportActionRow("Color-Coded Overlay (PNG)", Icons.Filled.Layers) {
                    showExportSheet = false
                    overlayPngLauncher.launch("${baseFilePrefix}_overlay.png")
                }
                ExportActionRow("Cumulative Change Map (PNG)", Icons.Filled.Layers) {
                    showExportSheet = false
                    cumulativePngLauncher.launch("${baseFilePrefix}_cumulative.png")
                }
                val mp4Suffix = buildList {
                    if (state.showChangedFramesOnly) add("Changed Frames Only")
                    if (state.isolateDiffPixelsOnly) add("Diff-Only +${state.diffDisplayBufferPx}px")
                }.joinToString(", ")
                val mp4Label = if (mp4Suffix.isNotEmpty()) {
                    "Annotated Comparison Video (MP4 — $mp4Suffix)"
                } else {
                    "Annotated Comparison Video (MP4)"
                }
                ExportActionRow(mp4Label, Icons.Filled.Movie) {
                    showExportSheet = false
                    videoMp4Launcher.launch("${baseFilePrefix}_annotated.mp4")
                }
                ExportActionRow("CSV Statistics (.csv)", Icons.Filled.TableChart) {
                    showExportSheet = false
                    csvLauncher.launch("${baseFilePrefix}_stats.csv")
                }
                ExportActionRow("JSON Analysis Data (.json)", Icons.Filled.TableChart) {
                    showExportSheet = false
                    jsonLauncher.launch("${baseFilePrefix}_results.json")
                }
                ExportActionRow("Self-Contained HTML Report (.html)", Icons.Filled.TableChart) {
                    showExportSheet = false
                    htmlLauncher.launch("${baseFilePrefix}_report.html")
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun StatPill(label: String, value: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(10.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun ExportActionRow(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
    ) {
        Icon(icon, contentDescription = null)
        Spacer(Modifier.width(10.dp))
        Text(label, modifier = Modifier.weight(1f))
        Icon(Icons.Filled.Download, contentDescription = null)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MicroMotionTelemetryCard(
    micro: MicroMotionStats,
    thresholdPx: Float,
    peakTimestampMs: Long?,
    peakMicroPx: Float,
    onJumpToPeakMicro: (() -> Unit)?
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (micro.regionMode == AnalysisRegionMode.DUAL_JOINT_ROI) {
                        "BUTT-JOINT MICRO-MOVEMENT (A vs B)"
                    } else {
                        "SUB-PIXEL MICRO-MOTION"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Surface(
                    color = if (micro.microMovementDetected) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        SuccessGreen.copy(alpha = 0.16f)
                    },
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = if (micro.microMovementDetected) "MOVEMENT DETECTED" else "STABLE",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (micro.microMovementDetected) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else SuccessGreen,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatPill(
                    label = "Zone A Shift",
                    value = String.format(
                        java.util.Locale.US,
                        "dx %.2f, dy %.2f (%.2f px)",
                        micro.primaryShift.dx,
                        micro.primaryShift.dy,
                        micro.primaryShift.magnitudePx
                    )
                )
                if (micro.secondaryShift != null) {
                    StatPill(
                        label = "Zone B Shift",
                        value = String.format(
                            java.util.Locale.US,
                            "dx %.2f, dy %.2f (%.2f px)",
                            micro.secondaryShift.dx,
                            micro.secondaryShift.dy,
                            micro.secondaryShift.magnitudePx
                        )
                    )
                }
                if (micro.relativeMagnitudePx != null) {
                    StatPill(
                        label = "Relative Joint Slip (B - A)",
                        value = String.format(
                            java.util.Locale.US,
                            "dx %.2f, dy %.2f (%.2f px)",
                            micro.relativeShiftDx ?: 0f,
                            micro.relativeShiftDy ?: 0f,
                            micro.relativeMagnitudePx
                        )
                    )
                }
                StatPill(
                    label = "Alert Threshold",
                    value = String.format(java.util.Locale.US, "%.2f px", thresholdPx)
                )
            }

            if (onJumpToPeakMicro != null && peakTimestampMs != null) {
                AssistChip(
                    onClick = onJumpToPeakMicro,
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.TrendingUp, contentDescription = null) },
                    label = {
                        Text(
                            "Peak Micro-Motion ${String.format(java.util.Locale.US, "%.2f px", peakMicroPx)} @ ${FormatUtils.formatTimestampMs(peakTimestampMs)}"
                        )
                    },
                    modifier = Modifier.testTag("jump_peak_micro_motion_chip")
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiffPlaybackControlCard(
    state: InspectorUiState,
    displayedFrames: List<FrameDiffStats>,
    onTogglePlay: () -> Unit,
    onStepFrame: (Int) -> Unit,
    onSelectFrame: (FrameDiffStats) -> Unit,
    onSetPlaybackFps: (Float) -> Unit,
    onToggleIsolateDiffOnly: () -> Unit,
    onToggleChangedOnly: () -> Unit,
    onSetBufferPx: (Int) -> Unit
) {
    val activeIdx = remember(displayedFrames, state.selectedFrame) {
        displayedFrames.indexOfFirst { it.frameIndex == state.selectedFrame?.frameIndex }
    }
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.testTag("diff_playback_controls_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "DIFF PLAYBACK & PIXEL ISOLATION",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                val posText = if (displayedFrames.isEmpty()) {
                    "0 / 0 frames"
                } else {
                    val idxLabel = if (activeIdx >= 0) activeIdx + 1 else 1
                    "$idxLabel / ${displayedFrames.size}"
                }
                Text(
                    text = posText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Play / Step Transport Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { onStepFrame(-1) },
                    enabled = displayedFrames.isNotEmpty(),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("prev_diff_frame_button")
                ) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous frame")
                }

                FilledTonalButton(
                    onClick = onTogglePlay,
                    enabled = displayedFrames.isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("play_pause_diff_button")
                ) {
                    Icon(
                        imageVector = if (state.isPlayingFrames) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            state.isPlayingFrames -> "Pause"
                            state.showChangedFramesOnly || state.isolateDiffPixelsOnly -> "Play Diff"
                            else -> "Play Frames"
                        }
                    )
                }

                IconButton(
                    onClick = { onStepFrame(1) },
                    enabled = displayedFrames.isNotEmpty(),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("next_diff_frame_button")
                ) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Next frame")
                }

                AssistChip(
                    onClick = {
                        val nextFps = when {
                            state.playbackFps < 3f -> 4f
                            state.playbackFps < 6f -> 8f
                            else -> 2f
                        }
                        onSetPlaybackFps(nextFps)
                    },
                    label = { Text("${state.playbackFps.roundToInt()} fps") },
                    modifier = Modifier.testTag("playback_speed_chip")
                )
            }

            if (displayedFrames.size > 1) {
                Slider(
                    value = activeIdx.coerceAtLeast(0).toFloat(),
                    onValueChange = { pos ->
                        val target = displayedFrames[pos.roundToInt().coerceIn(0, displayedFrames.lastIndex)]
                        onSelectFrame(target)
                    },
                    valueRange = 0f..(displayedFrames.lastIndex.toFloat()),
                    modifier = Modifier.testTag("diff_frame_scrub_slider")
                )
            }

            // Diff-only pixel isolation & changed-frames playback chips
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FilterChip(
                    selected = state.isolateDiffPixelsOnly,
                    onClick = onToggleIsolateDiffOnly,
                    leadingIcon = { Icon(Icons.Filled.Visibility, contentDescription = null) },
                    label = { Text("Diff Pixels Only") },
                    modifier = Modifier.testTag("isolate_diff_pixels_chip")
                )
                FilterChip(
                    selected = state.showChangedFramesOnly,
                    onClick = onToggleChangedOnly,
                    leadingIcon = { Icon(Icons.Filled.FilterList, contentDescription = null) },
                    label = { Text("Changed Frames Only") },
                    modifier = Modifier.testTag("playback_changed_frames_chip")
                )
            }

            // Adjustable surrounding pixel buffer
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Buffer Around Changed Pixels: ${state.diffDisplayBufferPx} px",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = if (state.isolateDiffPixelsOnly) "Isolated" else "Full Scene",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.isolateDiffPixelsOnly) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Slider(
                    value = state.diffDisplayBufferPx.toFloat(),
                    onValueChange = { onSetBufferPx(it.roundToInt().coerceIn(0, 40)) },
                    valueRange = 0f..40f,
                    modifier = Modifier.testTag("diff_buffer_slider")
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 4, 12, 24).forEach { presetPx ->
                        FilterChip(
                            selected = state.diffDisplayBufferPx == presetPx,
                            onClick = { onSetBufferPx(presetPx) },
                            label = { Text("${presetPx}px") },
                            modifier = Modifier.testTag("diff_buffer_preset_${presetPx}px")
                        )
                    }
                }
                if (!state.isolateDiffPixelsOnly) {
                    Text(
                        text = "Turn on 'Diff Pixels Only' above to hide unchanged background outside this ${state.diffDisplayBufferPx}px buffer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
