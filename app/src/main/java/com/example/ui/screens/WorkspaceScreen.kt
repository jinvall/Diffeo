package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.domain.model.AnalysisProgress
import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.AnalysisStatus
import com.example.domain.model.ComparisonSettings
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.NormalizedRect
import com.example.domain.model.RoiShapeType
import com.example.domain.model.VideoMetadata
import com.example.ui.WorkspaceUiState
import com.example.ui.components.ReferenceVideoPreview
import com.example.ui.components.RoiSelectorOverlay
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.SuccessGreen
import com.example.utils.FormatUtils
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkspaceScreen(
    state: WorkspaceUiState,
    settings: ComparisonSettings,
    activeProgress: AnalysisProgress?,
    onSelectReferenceVideo: (Uri) -> Unit,
    onSelectComparisonVideo: (Uri) -> Unit,
    onTogglePreviewPlay: () -> Unit,
    onPlaybackPositionUpdate: (Long) -> Unit,
    onPlaybackCompleted: () -> Unit,
    onSeekPreviewTimestamp: (Long) -> Unit,
    onStepPreviewFrame: (Int) -> Unit,
    onConfirmReferenceFrame: () -> Unit,
    onUpdateAnalysisName: (String) -> Unit,
    onUpdateSettings: ((ComparisonSettings) -> ComparisonSettings) -> Unit,
    onStartComparison: () -> Unit,
    onPauseAnalysis: (Long) -> Unit,
    onResumeAnalysis: (Long) -> Unit,
    onCancelAnalysis: (Long) -> Unit,
    onOpenInspector: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val referencePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> uri?.let(onSelectReferenceVideo) }
    )
    val comparisonPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> uri?.let(onSelectComparisonVideo) }
    )
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { _ -> onStartComparison() }
    )

    var timestampInput by remember { mutableStateOf("") }
    var timestampInputError by remember { mutableStateOf<String?>(null) }
    var showAdvancedOptions by remember { mutableStateOf(false) }

    val videoMimeFilter = remember {
        arrayOf("video/*", "video/mp4", "video/quicktime", "video/x-matroska")
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .testTag("workspace_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Hero Header Card
            item {
                Card(
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(144.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_pixel_diff_banner),
                            contentDescription = "Optical pixel comparison laboratory illustration",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color(0xAA0B0F17),
                                            Color(0xEA0B0F17)
                                        )
                                    )
                                )
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = "ON-DEVICE CPU ENGINE",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = "OFFLINE • SAF",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = stringResource(R.string.setup_title),
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = Color.White
                                )
                                Text(
                                    text = stringResource(R.string.setup_subtitle),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.8f)
                                )
                            }
                        }
                    }
                }
            }

            // Status / Error Banner
            if (state.errorMessage != null || state.statusMessage != null) {
                item {
                    val isError = state.errorMessage != null
                    Surface(
                        color = if (isError) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (isError) Icons.Filled.ErrorOutline else Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = if (isError) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = state.errorMessage ?: state.statusMessage.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isError) MaterialTheme.colorScheme.onSecondaryContainer
                                else MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }

            // Active Background Progress Card
            if (activeProgress != null &&
                (activeProgress.status == AnalysisStatus.RUNNING ||
                    activeProgress.status == AnalysisStatus.PAUSED ||
                    activeProgress.status == AnalysisStatus.COMPLETED)
            ) {
                item {
                    ActiveProgressCard(
                        progress = activeProgress,
                        isExhaustive = settings.scanEveryFrame,
                        onPause = { onPauseAnalysis(activeProgress.analysisId) },
                        onResume = { onResumeAnalysis(activeProgress.analysisId) },
                        onCancel = { onCancelAnalysis(activeProgress.analysisId) },
                        onInspect = onOpenInspector
                    )
                }
            }

            // Video Source Mode: Two Videos vs Single Video Self-Scan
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
                            text = "VIDEO SOURCE MODE",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = !settings.useSingleVideoSource,
                                onClick = { onUpdateSettings { it.copy(useSingleVideoSource = false) } },
                                label = { Text("Two Videos (Ref vs Comp)") },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("source_mode_dual_chip")
                            )
                            FilterChip(
                                selected = settings.useSingleVideoSource,
                                onClick = { onUpdateSettings { it.copy(useSingleVideoSource = true) } },
                                label = { Text("Single Video Scan") },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("source_mode_single_chip")
                            )
                        }
                        Text(
                            text = if (settings.useSingleVideoSource) {
                                "Single-Video Mode compares your locked baseline frame against all other frames in the same video—ideal for stationary butt-joint monitoring."
                            } else {
                                "Two-Video Mode compares a baseline frame from Video 1 against frames throughout Video 2."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Step 1: REFERENCE VIDEO
            item {
                VideoSelectorCard(
                    sectionTag = if (settings.useSingleVideoSource) "TARGET VIDEO (SINGLE SOURCE)" else stringResource(R.string.reference_video_label),
                    buttonLabel = if (state.referenceVideo == null) {
                        stringResource(R.string.select_reference_video)
                    } else {
                        stringResource(R.string.change_video)
                    },
                    metadata = state.referenceVideo,
                    buttonTestTag = "select_reference_video_button",
                    onPickVideo = { referencePickerLauncher.launch(videoMimeFilter) }
                )
            }

            // Step 2: REFERENCE FRAME SELECTION
            if (state.referenceVideo != null && state.referenceVideo.isSupported) {
                item {
                    val refMeta = state.referenceVideo
                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "REFERENCE FRAME SELECTOR",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                if (state.confirmedReferenceTimestampMs != null) {
                                    Surface(
                                        color = SuccessGreen.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Lock,
                                                contentDescription = null,
                                                tint = SuccessGreen,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "LOCKED @ ${FormatUtils.formatTimestampMs(state.confirmedReferenceTimestampMs)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = SuccessGreen
                                            )
                                        }
                                    }
                                }
                            }

                            ReferenceVideoPreview(
                                videoUriString = refMeta.uriString,
                                videoWidth = refMeta.width,
                                videoHeight = refMeta.height,
                                currentTimestampMs = state.currentPreviewTimestampMs,
                                isPlaying = state.isPlayingPreview,
                                previewBitmap = state.currentPreviewBitmap,
                                isDecodingFrame = state.isDecodingPreview,
                                onPlaybackPositionUpdate = onPlaybackPositionUpdate,
                                onPlaybackCompleted = onPlaybackCompleted
                            )

                            // Timeline Seek Slider
                            val maxDur = refMeta.durationMs.coerceAtLeast(1L).toFloat()
                            Slider(
                                value = state.currentPreviewTimestampMs.toFloat().coerceIn(0f, maxDur),
                                onValueChange = { onSeekPreviewTimestamp(it.toLong()) },
                                valueRange = 0f..maxDur,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("reference_seek_slider")
                            )

                            // Transport Controls: -1 Frame, Play/Pause, +1 Frame
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { onStepPreviewFrame(-1) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("step_backward_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                        contentDescription = "Step backward one frame"
                                    )
                                    Text("-1 Frame")
                                }

                                FilledTonalButton(
                                    onClick = onTogglePreviewPlay,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("ref_play_pause_button")
                                ) {
                                    Icon(
                                        imageVector = if (state.isPlayingPreview) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = if (state.isPlayingPreview) "Pause preview" else "Play preview"
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (state.isPlayingPreview) "Pause" else "Play")
                                }

                                OutlinedButton(
                                    onClick = { onStepPreviewFrame(1) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("step_forward_button")
                                ) {
                                    Text("+1 Frame")
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = "Step forward one frame"
                                    )
                                }
                            }

                            // Manual timestamp input
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = timestampInput,
                                    onValueChange = {
                                        timestampInput = it
                                        timestampInputError = null
                                    },
                                    label = { Text("Timestamp (e.g. 00:05.250 or 5.25)") },
                                    singleLine = true,
                                    isError = timestampInputError != null,
                                    leadingIcon = {
                                        Icon(Icons.Filled.Schedule, contentDescription = null)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("timestamp_input_field")
                                )
                                FilledTonalButton(
                                    onClick = {
                                        val parsed = FormatUtils.parseTimestampInputMs(timestampInput)
                                        if (parsed == null) {
                                            timestampInputError = "Invalid format"
                                        } else {
                                            onSeekPreviewTimestamp(parsed)
                                        }
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("ref_timestamp_apply_button")
                                ) {
                                    Text("Go")
                                }
                            }
                            if (timestampInputError != null) {
                                Text(
                                    text = timestampInputError!!,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }

                            Button(
                                onClick = onConfirmReferenceFrame,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("confirm_reference_button")
                            ) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.confirm_reference_frame))
                            }

                            // Locked baseline summary
                            if (state.confirmedReferenceBitmap != null && state.confirmedReferenceTimestampMs != null) {
                                val lockedImg = remember(state.confirmedReferenceBitmap) {
                                    state.confirmedReferenceBitmap.asImageBitmap()
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.medium)
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .border(1.dp, SuccessGreen.copy(alpha = 0.5f), MaterialTheme.shapes.medium)
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Image(
                                        bitmap = lockedImg,
                                        contentDescription = "Locked reference baseline thumbnail",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(84.dp, 52.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color.Black)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Fixed Comparison Baseline",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = SuccessGreen
                                        )
                                        Text(
                                            text = "Timestamp: ${FormatUtils.formatTimestampMs(state.confirmedReferenceTimestampMs)}",
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                        Text(
                                            text = "${refMeta.width} × ${refMeta.height} px",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Step 3: COMPARISON VIDEO (or Single-Video indicator)
            if (!settings.useSingleVideoSource) {
                item {
                    VideoSelectorCard(
                        sectionTag = stringResource(R.string.comparison_video_label),
                        buttonLabel = if (state.comparisonVideo == null) {
                            stringResource(R.string.select_comparison_video)
                        } else {
                            stringResource(R.string.change_video)
                        },
                        metadata = state.comparisonVideo,
                        buttonTestTag = "select_comparison_video_button",
                        onPickVideo = { comparisonPickerLauncher.launch(videoMimeFilter) }
                    )
                }
            } else if (state.referenceVideo?.isSupported == true) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("single_video_active_banner")
                    ) {
                        Text(
                            text = "Single-Video Mode active: scanning \"${state.referenceVideo.displayName}\" against your locked baseline frame.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            }

            // Step 3B: INSPECTION REGION & BUTT-JOINT MICRO-MOVEMENT
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "INSPECTION REGION & JOINT TRACKING",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Crop a box, place a circle/oval, or draw a freehand rope around a single region or both sides of a butt joint (Zone A vs Zone B).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AnalysisRegionMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = settings.regionMode == mode,
                                    onClick = { onUpdateSettings { it.copy(regionMode = mode) } },
                                    label = { Text(mode.label) },
                                    modifier = Modifier.testTag("roi_mode_${mode.name.lowercase()}")
                                )
                            }
                        }

                        if (settings.regionMode != AnalysisRegionMode.FULL_FRAME) {
                            val roiPreviewBitmap = state.confirmedReferenceBitmap ?: state.currentPreviewBitmap
                            if (roiPreviewBitmap != null) {
                                RoiSelectorOverlay(
                                    referenceBitmap = roiPreviewBitmap,
                                    regionMode = settings.regionMode,
                                    primaryRoi = settings.primaryRoi,
                                    secondaryRoi = settings.secondaryRoi,
                                    onSelectShapeType = { shape ->
                                        onUpdateSettings { s ->
                                            s.copy(
                                                primaryRoi = s.primaryRoi.copy(shapeType = shape),
                                                secondaryRoi = s.secondaryRoi.copy(shapeType = shape)
                                            )
                                        }
                                    },
                                    onUpdatePrimaryRoi = { rect ->
                                        onUpdateSettings { it.copy(primaryRoi = rect) }
                                    },
                                    onUpdateSecondaryRoi = { rect ->
                                        onUpdateSettings { it.copy(secondaryRoi = rect) }
                                    },
                                    onPresetVerticalJoint = {
                                        onUpdateSettings { s ->
                                            val shape = s.primaryRoi.shapeType
                                            val pA = if (shape == RoiShapeType.POLYGON_ROPE) {
                                                listOf(
                                                    NormalizedPoint(0.15f, 0.20f),
                                                    NormalizedPoint(0.47f, 0.20f),
                                                    NormalizedPoint(0.47f, 0.80f),
                                                    NormalizedPoint(0.15f, 0.80f)
                                                )
                                            } else emptyList()
                                            val pB = if (shape == RoiShapeType.POLYGON_ROPE) {
                                                listOf(
                                                    NormalizedPoint(0.53f, 0.20f),
                                                    NormalizedPoint(0.85f, 0.20f),
                                                    NormalizedPoint(0.85f, 0.80f),
                                                    NormalizedPoint(0.53f, 0.80f)
                                                )
                                            } else emptyList()
                                            s.copy(
                                                primaryRoi = NormalizedRect(0.15f, 0.20f, 0.47f, 0.80f, shape, pA),
                                                secondaryRoi = NormalizedRect(0.53f, 0.20f, 0.85f, 0.80f, shape, pB)
                                            )
                                        }
                                    },
                                    onPresetHorizontalJoint = {
                                        onUpdateSettings { s ->
                                            val shape = s.primaryRoi.shapeType
                                            val pA = if (shape == RoiShapeType.POLYGON_ROPE) {
                                                listOf(
                                                    NormalizedPoint(0.20f, 0.15f),
                                                    NormalizedPoint(0.80f, 0.15f),
                                                    NormalizedPoint(0.80f, 0.47f),
                                                    NormalizedPoint(0.20f, 0.47f)
                                                )
                                            } else emptyList()
                                            val pB = if (shape == RoiShapeType.POLYGON_ROPE) {
                                                listOf(
                                                    NormalizedPoint(0.20f, 0.53f),
                                                    NormalizedPoint(0.80f, 0.53f),
                                                    NormalizedPoint(0.80f, 0.85f),
                                                    NormalizedPoint(0.20f, 0.85f)
                                                )
                                            } else emptyList()
                                            s.copy(
                                                primaryRoi = NormalizedRect(0.20f, 0.15f, 0.80f, 0.47f, shape, pA),
                                                secondaryRoi = NormalizedRect(0.20f, 0.53f, 0.80f, 0.85f, shape, pB)
                                            )
                                        }
                                    }
                                )
                            } else {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = MaterialTheme.shapes.medium,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Select and preview a video above to crop, place a circle, or draw a freehand rope directly on your frame.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Micro-Movement Alert Threshold",
                                    style = MaterialTheme.typography.labelMedium
                                )
                                Text(
                                    text = String.format(java.util.Locale.US, "%.2f px", settings.microMotionThresholdPx),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = settings.microMotionThresholdPx,
                                onValueChange = { v ->
                                    val snapped = ((v * 20f).roundToInt() / 20f).coerceIn(0.05f, 2.00f)
                                    onUpdateSettings { it.copy(microMotionThresholdPx = snapped) }
                                },
                                valueRange = 0.05f..2.00f,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("micro_motion_threshold_slider")
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Sub-Pixel Micro-Motion Tracking", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Measures < 0.05 px displacement and relative B-vs-A joint slip.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = settings.enableSubPixelTracking,
                                    onCheckedChange = { checked ->
                                        onUpdateSettings { it.copy(enableSubPixelTracking = checked) }
                                    },
                                    modifier = Modifier.testTag("workspace_subpixel_switch")
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Native Resolution in ROI Mode", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Processes up to 1920p for crisp micro-movement sensitivity.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = settings.useNativeResolutionForRoi,
                                    onCheckedChange = { checked ->
                                        onUpdateSettings { it.copy(useNativeResolutionForRoi = checked) }
                                    },
                                    modifier = Modifier.testTag("workspace_native_res_roi_switch")
                                )
                            }
                        }
                    }
                }
            }

            // Step 4: THRESHOLD, ADVANCED SETTINGS & START COMPARISON
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "COMPARISON CONFIGURATION",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "D(x,y) > ${settings.threshold}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        OutlinedTextField(
                            value = state.analysisName,
                            onValueChange = onUpdateAnalysisName,
                            label = { Text("Analysis Name (optional)") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("analysis_name_input")
                        )

                        Text(
                            text = "Pixel Difference Threshold: ${settings.threshold} / 255",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "Higher values ignore subtle compression noise or lighting flicker; lower values catch faint pixel shifts.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = settings.threshold.toFloat(),
                            onValueChange = { value ->
                                onUpdateSettings { it.copy(threshold = value.roundToInt()) }
                            },
                            valueRange = 0f..255f,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("threshold_slider")
                        )

                        // Expandable advanced options
                        OutlinedButton(
                            onClick = { showAdvancedOptions = !showAdvancedOptions },
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("toggle_advanced_settings_button")
                        ) {
                            Icon(Icons.Filled.Tune, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (showAdvancedOptions) "Hide Advanced Options" else "Advanced Options (Scan Rate, Alignment)")
                            Spacer(Modifier.weight(1f))
                            Icon(
                                imageVector = if (showAdvancedOptions) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = null
                            )
                        }

                        AnimatedVisibility(visible = showAdvancedOptions) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.medium)
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Scan Every Frame (Exhaustive)", style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            if (settings.scanEveryFrame) "Analyzes 100% of decoded frames."
                                            else "Sampled every ${settings.samplingIntervalMs} ms to save battery & time.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = settings.scanEveryFrame,
                                        onCheckedChange = { checked ->
                                            onUpdateSettings { it.copy(scanEveryFrame = checked) }
                                        }
                                    )
                                }

                                if (!settings.scanEveryFrame) {
                                    Text(
                                        "Sampling Interval: ${settings.samplingIntervalMs} ms",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    Slider(
                                        value = settings.samplingIntervalMs.toFloat(),
                                        onValueChange = { v ->
                                            val stepped = ((v / 100f).roundToInt() * 100L).coerceIn(100L, 5000L)
                                            onUpdateSettings { it.copy(samplingIntervalMs = stepped) }
                                        },
                                        valueRange = 100f..5000f
                                    )
                                }

                                HorizontalDivider()

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Optional Image Alignment", style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            "Corrects small camera shake without altering the reference frame.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = settings.enableImageAlignment,
                                        onCheckedChange = { checked ->
                                            onUpdateSettings { it.copy(enableImageAlignment = checked) }
                                        }
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Brightness Normalization", style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            "Compensates global exposure drift between recordings.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = settings.enableBrightnessNormalization,
                                        onCheckedChange = { checked ->
                                            onUpdateSettings { it.copy(enableBrightnessNormalization = checked) }
                                        }
                                    )
                                }
                            }
                        }

                        val readyToStart = state.referenceVideo?.isSupported == true &&
                            state.confirmedReferenceTimestampMs != null &&
                            (settings.useSingleVideoSource || state.comparisonVideo?.isSupported == true) &&
                            activeProgress?.status != AnalysisStatus.RUNNING

                        Button(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.POST_NOTIFICATIONS
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (!granted) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        return@Button
                                    }
                                }
                                onStartComparison()
                            },
                            enabled = readyToStart,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("start_comparison_button")
                        ) {
                            Icon(Icons.Filled.Compare, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.start_comparison),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }

                        if (!readyToStart) {
                            val hint = when {
                                state.referenceVideo == null -> "1. Select a reference video."
                                state.confirmedReferenceTimestampMs == null -> "2. Lock a reference frame using \"Use Current Frame as Reference\"."
                                !settings.useSingleVideoSource && state.comparisonVideo == null -> "3. Select a comparison video or switch to Single Video Scan."
                                else -> "Processing already active."
                            }
                            Text(
                                text = hint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoSelectorCard(
    sectionTag: String,
    buttonLabel: String,
    metadata: VideoMetadata?,
    buttonTestTag: String,
    onPickVideo: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.VideoFile,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = sectionTag,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                FilledTonalButton(
                    onClick = onPickVideo,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag(buttonTestTag)
                ) {
                    Icon(Icons.Filled.Movie, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(buttonLabel)
                }
            }

            if (metadata == null) {
                Text(
                    text = "Supports MP4, MOV, and MKV containers decoded on-device via MediaCodec.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    text = metadata.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (!metadata.isSupported) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(
                            text = metadata.supportError ?: "Unsupported video format or codec.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        MetadataChip("Duration", FormatUtils.formatShortDurationMs(metadata.durationMs))
                        MetadataChip("Resolution", "${metadata.width}×${metadata.height}")
                        MetadataChip("FPS", String.format(java.util.Locale.US, "%.1f", metadata.frameRate))
                        MetadataChip("Codec", metadata.codec)
                        if (metadata.fileSizeBytes > 0L) {
                            MetadataChip("Size", FormatUtils.formatFileSize(metadata.fileSizeBytes))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetadataChip(label: String, value: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$label:",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun ActiveProgressCard(
    progress: AnalysisProgress,
    isExhaustive: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onInspect: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when (progress.status) {
                        AnalysisStatus.RUNNING -> "COMPARISON RUNNING"
                        AnalysisStatus.PAUSED -> "COMPARISON PAUSED"
                        AnalysisStatus.COMPLETED -> "COMPARISON COMPLETE"
                        AnalysisStatus.CANCELLED -> "COMPARISON CANCELLED"
                        AnalysisStatus.FAILED -> "COMPARISON FAILED"
                        AnalysisStatus.QUEUED -> "QUEUED"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                AssistChip(
                    onClick = {},
                    label = {
                        Text(
                            if (isExhaustive) "Exhaustive" else "Sampled",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                )
            }

            LinearProgressIndicator(
                progress = { progress.progressFraction.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Frames: ${progress.framesAnalyzed} / ~${progress.estimatedTotalFrames.coerceAtLeast(progress.framesAnalyzed)}",
                    style = MaterialTheme.typography.labelMedium
                )
                Text(
                    text = progress.etaMs?.let { "ETA ${FormatUtils.formatShortDurationMs(it)}" } ?: "Estimating ETA...",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = "Cumulative changed: ${FormatUtils.formatPixelCount(progress.cumulativeChangedPixels)} px (${FormatUtils.formatPercentage(progress.cumulativeChangedPercentage)})",
                style = MaterialTheme.typography.bodySmall
            )

            if (progress.latestMicroMotionPx != null) {
                Text(
                    text = "Latest micro-motion: ${String.format(java.util.Locale.US, "%.3f px", progress.latestMicroMotionPx)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }

            if (!progress.lastAlignmentMessage.isNullOrBlank()) {
                Text(
                    text = "Alignment: ${progress.lastAlignmentMessage}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (progress.status == AnalysisStatus.RUNNING) {
                    OutlinedButton(
                        onClick = onPause,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("pause_resume_button")
                    ) {
                        Icon(Icons.Filled.Pause, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Pause")
                    }
                } else if (progress.status == AnalysisStatus.PAUSED) {
                    Button(
                        onClick = onResume,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("pause_resume_button")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Resume")
                    }
                }

                if (progress.status == AnalysisStatus.RUNNING || progress.status == AnalysisStatus.PAUSED) {
                    OutlinedButton(
                        onClick = onCancel,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ErrorRed),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("cancel_analysis_button")
                    ) {
                        Icon(Icons.Filled.Cancel, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Cancel")
                    }
                } else {
                    Button(
                        onClick = onInspect,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("open_results_button")
                    ) {
                        Text("Inspect Results")
                    }
                }
            }
        }
    }
}
