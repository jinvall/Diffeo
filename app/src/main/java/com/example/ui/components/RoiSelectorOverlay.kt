package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.NormalizedRect
import kotlin.math.hypot

private enum class DragTarget {
    NONE,
    PRIMARY_MOVE,
    PRIMARY_RESIZE,
    SECONDARY_MOVE,
    SECONDARY_RESIZE
}

/**
 * Interactive overlay over the locked reference frame allowing users to drag and resize
 * one ROI box (Selected Region) or two ROI boxes (Piece A vs Piece B across a butt joint).
 */
@Composable
fun RoiSelectorOverlay(
    referenceBitmap: Bitmap,
    regionMode: AnalysisRegionMode,
    primaryRoi: NormalizedRect,
    secondaryRoi: NormalizedRect,
    onUpdatePrimaryRoi: (NormalizedRect) -> Unit,
    onUpdateSecondaryRoi: (NormalizedRect) -> Unit,
    onPresetVerticalJoint: () -> Unit,
    onPresetHorizontalJoint: () -> Unit,
    modifier: Modifier = Modifier
) {
    val aspect = (referenceBitmap.width.toFloat() / referenceBitmap.height.coerceAtLeast(1).toFloat())
        .coerceIn(0.55f, 2.3f)

    val latestPrimary by rememberUpdatedState(primaryRoi)
    val latestSecondary by rememberUpdatedState(secondaryRoi)
    val latestMode by rememberUpdatedState(regionMode)
    val latestOnPrimary by rememberUpdatedState(onUpdatePrimaryRoi)
    val latestOnSecondary by rememberUpdatedState(onUpdateSecondaryRoi)

    var activeDrag by remember { mutableStateOf(DragTarget.NONE) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
                .clip(MaterialTheme.shapes.medium)
                .background(Color.Black)
                .pointerInput(regionMode) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val nx = startOffset.x / w
                            val ny = startOffset.y / h

                            val handleThresholdPx = 44f
                            fun nearBottomRight(r: NormalizedRect): Boolean {
                                val hx = r.right * w
                                val hy = r.bottom * h
                                return hypot(startOffset.x - hx, startOffset.y - hy) <= handleThresholdPx
                            }
                            fun inside(r: NormalizedRect): Boolean {
                                return nx in r.left..r.right && ny in r.top..r.bottom
                            }

                            activeDrag = when {
                                latestMode == AnalysisRegionMode.DUAL_JOINT_ROI && nearBottomRight(latestSecondary) ->
                                    DragTarget.SECONDARY_RESIZE
                                nearBottomRight(latestPrimary) ->
                                    DragTarget.PRIMARY_RESIZE
                                latestMode == AnalysisRegionMode.DUAL_JOINT_ROI && inside(latestSecondary) ->
                                    DragTarget.SECONDARY_MOVE
                                inside(latestPrimary) ->
                                    DragTarget.PRIMARY_MOVE
                                else -> DragTarget.NONE
                            }
                        },
                        onDragEnd = { activeDrag = DragTarget.NONE },
                        onDragCancel = { activeDrag = DragTarget.NONE },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val dx = dragAmount.x / w
                            val dy = dragAmount.y / h
                            val minSize = 0.08f

                            when (activeDrag) {
                                DragTarget.PRIMARY_MOVE -> {
                                    val r = latestPrimary
                                    val rw = r.right - r.left
                                    val rh = r.bottom - r.top
                                    val nl = (r.left + dx).coerceIn(0f, 1f - rw)
                                    val nt = (r.top + dy).coerceIn(0f, 1f - rh)
                                    latestOnPrimary(NormalizedRect(nl, nt, nl + rw, nt + rh))
                                }
                                DragTarget.PRIMARY_RESIZE -> {
                                    val r = latestPrimary
                                    val nr = (r.right + dx).coerceIn(r.left + minSize, 1f)
                                    val nb = (r.bottom + dy).coerceIn(r.top + minSize, 1f)
                                    latestOnPrimary(r.copy(right = nr, bottom = nb))
                                }
                                DragTarget.SECONDARY_MOVE -> {
                                    val r = latestSecondary
                                    val rw = r.right - r.left
                                    val rh = r.bottom - r.top
                                    val nl = (r.left + dx).coerceIn(0f, 1f - rw)
                                    val nt = (r.top + dy).coerceIn(0f, 1f - rh)
                                    latestOnSecondary(NormalizedRect(nl, nt, nl + rw, nt + rh))
                                }
                                DragTarget.SECONDARY_RESIZE -> {
                                    val r = latestSecondary
                                    val nr = (r.right + dx).coerceIn(r.left + minSize, 1f)
                                    val nb = (r.bottom + dy).coerceIn(r.top + minSize, 1f)
                                    latestOnSecondary(r.copy(right = nr, bottom = nb))
                                }
                                DragTarget.NONE -> Unit
                            }
                        }
                    )
                }
        ) {
            val img = remember(referenceBitmap) { referenceBitmap.asImageBitmap() }
            Image(
                bitmap = img,
                contentDescription = "Region of interest selector canvas",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize()
            )

            Canvas(modifier = Modifier.fillMaxSize()) {
                val cw = size.width
                val ch = size.height

                fun drawRoiBox(r: NormalizedRect, color: Color) {
                    val left = r.left * cw
                    val top = r.top * ch
                    val right = r.right * cw
                    val bottom = r.bottom * ch
                    drawRect(
                        color = color.copy(alpha = 0.16f),
                        topLeft = Offset(left, top),
                        size = Size(right - left, bottom - top)
                    )
                    drawRect(
                        color = color,
                        topLeft = Offset(left, top),
                        size = Size(right - left, bottom - top),
                        style = Stroke(width = 3.dp.toPx())
                    )
                    // Bottom-right resize handle
                    drawCircle(
                        color = color,
                        radius = 8.dp.toPx(),
                        center = Offset(right, bottom)
                    )
                    drawCircle(
                        color = Color.Black,
                        radius = 3.dp.toPx(),
                        center = Offset(right, bottom)
                    )
                }

                drawRoiBox(primaryRoi, Color(0xFF22D3EE))
                if (regionMode == AnalysisRegionMode.DUAL_JOINT_ROI) {
                    drawRoiBox(secondaryRoi, Color(0xFFFBBF24))
                }
            }

            // Legend badge
            Surface(
                color = Color.Black.copy(alpha = 0.72f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
            ) {
                Text(
                    text = if (regionMode == AnalysisRegionMode.DUAL_JOINT_ROI) {
                        "Drag Zone A (Cyan) & Zone B (Amber) • Corner dot resizes"
                    } else {
                        "Drag Region Box • Corner dot resizes"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        if (regionMode == AnalysisRegionMode.DUAL_JOINT_ROI) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onPresetVerticalJoint,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("preset_vertical_joint_button")
                ) {
                    Text("Split Vertical Joint (A | B)", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = onPresetHorizontalJoint,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("preset_horizontal_joint_button")
                ) {
                    Text("Split Horizontal Joint", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
