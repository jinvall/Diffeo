package com.example.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.ComparisonSettings
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: ComparisonSettings,
    onUpdateSettings: ((ComparisonSettings) -> ComparisonSettings) -> Unit,
    onResetDefaults: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Comparison Settings", style = MaterialTheme.typography.headlineSmall)
                    OutlinedButton(
                        onClick = onResetDefaults,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("reset_settings_button")
                    ) {
                        Icon(Icons.Filled.RestartAlt, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Defaults")
                    }
                }
            }

            // Threshold
            item {
                SettingCard(
                    title = "Pixel Difference Threshold: ${settings.threshold} / 255",
                    explanation = "Uses D(x,y) = max(|R1-R2|, |G1-G2|, |B1-B2|). A pixel is marked changed when D(x,y) > ${settings.threshold}. Default is 25."
                ) {
                    Slider(
                        value = settings.threshold.toFloat(),
                        onValueChange = { v -> onUpdateSettings { it.copy(threshold = v.roundToInt()) } },
                        valueRange = 0f..255f,
                        modifier = Modifier.testTag("settings_threshold_slider")
                    )
                }
            }

            // Scan rate
            item {
                SettingCard(
                    title = "Frame Scanning Mode",
                    explanation = "Exhaustive mode scans every decoded frame. Interval scanning skips intermediate frames to reduce processing time and battery usage on long recordings."
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Scan Every Frame", style = MaterialTheme.typography.titleSmall)
                        Switch(
                            checked = settings.scanEveryFrame,
                            onCheckedChange = { checked -> onUpdateSettings { it.copy(scanEveryFrame = checked) } },
                            modifier = Modifier.testTag("settings_scan_every_frame_switch")
                        )
                    }
                    if (!settings.scanEveryFrame) {
                        Spacer(Modifier.height(8.dp))
                        Text("Sampling Interval: ${settings.samplingIntervalMs} ms", style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = settings.samplingIntervalMs.toFloat(),
                            onValueChange = { v ->
                                val rounded = ((v / 100f).roundToInt() * 100L).coerceIn(100L, 5000L)
                                onUpdateSettings { it.copy(samplingIntervalMs = rounded) }
                            },
                            valueRange = 100f..5000f
                        )
                    }
                }
            }

            // Alignment & Brightness
            item {
                SettingCard(
                    title = "Alignment & Lighting Compensation",
                    explanation = "Optional alignment corrects small camera shifts without altering the reference image. Brightness normalization adjusts global exposure drift without erasing localized object changes."
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Enable Image Alignment", style = MaterialTheme.typography.titleSmall)
                        Switch(
                            checked = settings.enableImageAlignment,
                            onCheckedChange = { checked -> onUpdateSettings { it.copy(enableImageAlignment = checked) } },
                            modifier = Modifier.testTag("settings_alignment_switch")
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Enable Brightness Normalization", style = MaterialTheme.typography.titleSmall)
                        Switch(
                            checked = settings.enableBrightnessNormalization,
                            onCheckedChange = { checked -> onUpdateSettings { it.copy(enableBrightnessNormalization = checked) } },
                            modifier = Modifier.testTag("settings_brightness_switch")
                        )
                    }
                }
            }

            // Region Detection
            item {
                SettingCard(
                    title = "Changed-Region Detection",
                    explanation = "Groups neighboring changed pixels into regions and filters out isolated speckling smaller than the minimum pixel count."
                ) {
                    Text(
                        "Minimum Changed-Region Size: ${settings.minRegionSizePixels} pixels",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Slider(
                        value = settings.minRegionSizePixels.toFloat(),
                        onValueChange = { v ->
                            onUpdateSettings { it.copy(minRegionSizePixels = v.roundToInt().coerceIn(1, 500)) }
                        },
                        valueRange = 1f..500f
                    )
                    Spacer(Modifier.height(6.dp))
                    val sensLabel = when {
                        settings.regionSensitivity >= 0.75f -> "High (8-connected, fine regions)"
                        settings.regionSensitivity <= 0.25f -> "Low (4-connected, strict)"
                        else -> "Balanced"
                    }
                    Text(
                        "Region Detection Sensitivity: $sensLabel",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Slider(
                        value = settings.regionSensitivity,
                        onValueChange = { v -> onUpdateSettings { it.copy(regionSensitivity = v) } },
                        valueRange = 0f..1f
                    )
                }
            }

            // Resolution Cap for RAM safety
            item {
                SettingCard(
                    title = "Processing Resolution Cap: ${settings.maxAnalysisDimension}px",
                    explanation = "Bounds memory usage on limited-RAM devices while preserving aspect ratio. Larger caps increase detail at the cost of slower CPU decoding."
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(480, 720, 960, 1080, 1920).forEach { dim ->
                            FilterChip(
                                selected = settings.maxAnalysisDimension == dim,
                                onClick = { onUpdateSettings { it.copy(maxAnalysisDimension = dim) } },
                                label = { Text("${dim}p") }
                            )
                        }
                    }
                }
            }

            // Micro-Movement & ROI Precision
            item {
                SettingCard(
                    title = "Micro-Movement, Single-Video & ROI Shapes",
                    explanation = "Optionally scan within a single video source and pick Crop/Box, Circle/Oval, or Freehand Rope shapes across a butt joint (Zone A vs Zone B)."
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Single-Video Source Mode", style = MaterialTheme.typography.titleSmall)
                        Switch(
                            checked = settings.useSingleVideoSource,
                            onCheckedChange = { checked -> onUpdateSettings { it.copy(useSingleVideoSource = checked) } },
                            modifier = Modifier.testTag("settings_single_video_switch")
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.example.domain.model.AnalysisRegionMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.regionMode == mode,
                                onClick = { onUpdateSettings { it.copy(regionMode = mode) } },
                                label = { Text(mode.label) },
                                modifier = Modifier.testTag("settings_roi_mode_${mode.name.lowercase()}")
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.example.domain.model.RoiShapeType.entries.forEach { shape ->
                            FilterChip(
                                selected = settings.primaryRoi.shapeType == shape,
                                onClick = {
                                    onUpdateSettings { s ->
                                        s.copy(
                                            primaryRoi = s.primaryRoi.copy(shapeType = shape),
                                            secondaryRoi = s.secondaryRoi.copy(shapeType = shape)
                                        )
                                    }
                                },
                                label = { Text(shape.label) },
                                modifier = Modifier.testTag("settings_roi_shape_${shape.name.lowercase()}")
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Sub-Pixel Micro-Motion Tracking", style = MaterialTheme.typography.titleSmall)
                        Switch(
                            checked = settings.enableSubPixelTracking,
                            onCheckedChange = { checked -> onUpdateSettings { it.copy(enableSubPixelTracking = checked) } },
                            modifier = Modifier.testTag("settings_subpixel_switch")
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Micro-Movement Alert Threshold: ${String.format(java.util.Locale.US, "%.2f px", settings.microMotionThresholdPx)}",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Slider(
                        value = settings.microMotionThresholdPx,
                        onValueChange = { v ->
                            val snapped = ((v * 20f).roundToInt() / 20f).coerceIn(0.05f, 2.00f)
                            onUpdateSettings { it.copy(microMotionThresholdPx = snapped) }
                        },
                        valueRange = 0.05f..2.00f,
                        modifier = Modifier.testTag("settings_micro_motion_threshold_slider")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Native Resolution for ROI (up to 1920p)", style = MaterialTheme.typography.titleSmall)
                        Switch(
                            checked = settings.useNativeResolutionForRoi,
                            onCheckedChange = { checked -> onUpdateSettings { it.copy(useNativeResolutionForRoi = checked) } },
                            modifier = Modifier.testTag("settings_native_roi_res_switch")
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Isolate Diff Pixels Only by Default", style = MaterialTheme.typography.titleSmall)
                        Switch(
                            checked = settings.isolateDiffPixelsOnly,
                            onCheckedChange = { checked -> onUpdateSettings { it.copy(isolateDiffPixelsOnly = checked) } },
                            modifier = Modifier.testTag("settings_isolate_diff_switch")
                        )
                    }
                    Text(
                        "Diff Context Buffer: ${settings.diffDisplayBufferPx} px around changed pixels",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Slider(
                        value = settings.diffDisplayBufferPx.toFloat(),
                        onValueChange = { v ->
                            onUpdateSettings { it.copy(diffDisplayBufferPx = v.roundToInt().coerceIn(0, 40)) }
                        },
                        valueRange = 0f..40f,
                        modifier = Modifier.testTag("settings_diff_buffer_slider")
                    )
                }
            }

            // Background execution transparency note
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Filled.BatterySaver,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Long-running comparisons run via WorkManager as a data-sync foreground job. Android OS battery optimizations and foreground-service quotas (such as Android 15+ dataSync limits) may pause or restrict multi-hour background tasks when the device sleeps.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun SettingCard(
    title: String,
    explanation: String,
    content: @Composable () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                explanation,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            content()
        }
    }
}
