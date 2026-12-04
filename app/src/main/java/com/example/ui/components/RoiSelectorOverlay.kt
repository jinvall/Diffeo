package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.NormalizedRect
import com.example.domain.model.RoiShapeType
import com.example.processing.RoiMaskHelper
import kotlin.math.hypot

private enum class DragTarget {
    NONE,
    PRIMARY_MOVE,
    PRIMARY_RESIZE,
    SECONDARY_MOVE,
    SECONDARY_RESIZE,
    ROPE_DRAW_PRIMARY,
    ROPE_DRAW_SECONDARY
}

/**
 * Interactive overlay over the reference frame supporting:
 * - Crop / Box (Rectangle) move & resize
 * - Circle / Oval (Ellipse) move & resize
 * - Freehand Rope (Lasso / Polygon) finger drawing around Zone A and/or Zone B
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoiSelectorOverlay(
    referenceBitmap: Bitmap,
    regionMode: AnalysisRegionMode,
    primaryRoi: NormalizedRect,
    secondaryRoi: NormalizedRect,
    onSelectShapeType: (RoiShapeType) -> Unit,
    onUpdatePrimaryRoi: (NormalizedRect) -> Unit,
    onUpdateSecondaryRoi: (NormalizedRect) -> Unit,
    onPresetVerticalJoint: () -> Unit,
    onPresetHorizontalJoint: () -> Unit,
    modifier: Modifier = Modifier
) {
    val aspect = (referenceBitmap.width.toFloat() / referenceBitmap.height.coerceAtLeast(1).toFloat())
        .coerceIn(0.55f, 2.3f)

    val activeShape = primaryRoi.shapeType
    var ropeActiveZoneIsSecondary by remember { mutableStateOf(false) }

    val latestPrimary by rememberUpdatedState(primaryRoi)
    val latestSecondary by rememberUpdatedState(secondaryRoi)
    val latestMode by rememberUpdatedState(regionMode)
    val latestShape by rememberUpdatedState(activeShape)
    val latestRopeTargetSecondary by rememberUpdatedState(ropeActiveZoneIsSecondary)
    val latestOnPrimary by rememberUpdatedState(onUpdatePrimaryRoi)
    val latestOnSecondary by rememberUpdatedState(onUpdateSecondaryRoi)

    var activeDrag by remember { mutableStateOf(DragTarget.NONE) }
    val liveRopeStroke = remember { mutableStateListOf<NormalizedPoint>() }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Shape selector chips: Crop/Box, Circle/Oval, Freehand Rope
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            RoiShapeType.entries.forEach { shape ->
                FilterChip(
                    selected = activeShape == shape,
                    onClick = { onSelectShapeType(shape) },
                    label = { Text(shape.label) },
                    modifier = Modifier.testTag("roi_shape_${shape.name.lowercase()}")
                )
            }
        }

        // When drawing Freehand Rope in Dual Joint mode, let user pick which side of the joint to rope
        if (activeShape == RoiShapeType.POLYGON_ROPE && regionMode == AnalysisRegionMode.DUAL_JOINT_ROI) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !ropeActiveZoneIsSecondary,
                    onClick = { ropeActiveZoneIsSecondary = false },
                    label = { Text("Draw Rope A (Cyan)") },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("rope_target_a_chip")
                )
                FilterChip(
                    selected = ropeActiveZoneIsSecondary,
                    onClick = { ropeActiveZoneIsSecondary = true },
                    label = { Text("Draw Rope B (Amber)") },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("rope_target_b_chip")
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
                .clip(MaterialTheme.shapes.medium)
                .background(Color.Black)
                .pointerInput(regionMode, activeShape) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val nx = (startOffset.x / w).coerceIn(0f, 1f)
                            val ny = (startOffset.y / h).coerceIn(0f, 1f)

                            if (latestShape == RoiShapeType.POLYGON_ROPE) {
                                liveRopeStroke.clear()
                                liveRopeStroke.add(NormalizedPoint(nx, ny))
                                activeDrag = if (latestMode == AnalysisRegionMode.DUAL_JOINT_ROI && latestRopeTargetSecondary) {
                                    DragTarget.ROPE_DRAW_SECONDARY
                                } else {
                                    DragTarget.ROPE_DRAW_PRIMARY
                                }
                                return@detectDragGestures
                            }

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
                        onDragEnd = {
                            if (activeDrag == DragTarget.ROPE_DRAW_PRIMARY || activeDrag == DragTarget.ROPE_DRAW_SECONDARY) {
                                val simplified = RoiMaskHelper.simplifyPolygon(liveRopeStroke.toList())
                                if (simplified.size >= 3) {
                                    val polyRect = NormalizedRect.fromPolygon(simplified)
                                    if (activeDrag == DragTarget.ROPE_DRAW_SECONDARY) {
                                        latestOnSecondary(polyRect)
                                    } else {
                                        latestOnPrimary(polyRect)
                                    }
                                }
                                liveRopeStroke.clear()
                            }
                            activeDrag = DragTarget.NONE
                        },
                        onDragCancel = {
                            liveRopeStroke.clear()
                            activeDrag = DragTarget.NONE
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)

                            if (activeDrag == DragTarget.ROPE_DRAW_PRIMARY || activeDrag == DragTarget.ROPE_DRAW_SECONDARY) {
                                val nx = (change.position.x / w).coerceIn(0f, 1f)
                                val ny = (change.position.y / h).coerceIn(0f, 1f)
                                val last = liveRopeStroke.lastOrNull()
                                if (last == null || hypot((nx - last.x).toDouble(), (ny - last.y).toDouble()) >= 0.008) {
                                    liveRopeStroke.add(NormalizedPoint(nx, ny))
                                }
                                return@detectDragGestures
                            }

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
                                    latestOnPrimary(r.copy(left = nl, top = nt, right = nl + rw, bottom = nt + rh))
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
                                    latestOnSecondary(r.copy(left = nl, top = nt, right = nl + rw, bottom = nt + rh))
                                }
                                DragTarget.SECONDARY_RESIZE -> {
                                    val r = latestSecondary
                                    val nr = (r.right + dx).coerceIn(r.left + minSize, 1f)
                                    val nb = (r.bottom + dy).coerceIn(r.top + minSize, 1f)
                                    latestOnSecondary(r.copy(right = nr, bottom = nb))
                                }
                                else -> Unit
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

                fun drawShapeRoi(r: NormalizedRect, color: Color) {
                    val left = r.left * cw
                    val top = r.top * ch
                    val right = r.right * cw
                    val bottom = r.bottom * ch
                    val wBox = right - left
                    val hBox = bottom - top

                    when (r.shapeType) {
                        RoiShapeType.RECTANGLE -> {
                            drawRect(
                                color = color.copy(alpha = 0.16f),
                                topLeft = Offset(left, top),
                                size = Size(wBox, hBox)
                            )
                            drawRect(
                                color = color,
                                topLeft = Offset(left, top),
                                size = Size(wBox, hBox),
                                style = Stroke(width = 3.dp.toPx())
                            )
                            drawCircle(color = color, radius = 8.dp.toPx(), center = Offset(right, bottom))
                            drawCircle(color = Color.Black, radius = 3.dp.toPx(), center = Offset(right, bottom))
                        }
                        RoiShapeType.ELLIPSE -> {
                            drawOval(
                                color = color.copy(alpha = 0.16f),
                                topLeft = Offset(left, top),
                                size = Size(wBox, hBox)
                            )
                            drawOval(
                                color = color,
                                topLeft = Offset(left, top),
                                size = Size(wBox, hBox),
                                style = Stroke(width = 3.dp.toPx())
                            )
                            drawCircle(color = color, radius = 8.dp.toPx(), center = Offset(right, bottom))
                            drawCircle(color = Color.Black, radius = 3.dp.toPx(), center = Offset(right, bottom))
                        }
                        RoiShapeType.POLYGON_ROPE -> {
                            if (r.polygonPoints.size >= 3) {
                                val path = Path().apply {
                                    r.polygonPoints.forEachIndexed { idx, pt ->
                                        val px = pt.x * cw
                                        val py = pt.y * ch
                                        if (idx == 0) moveTo(px, py) else lineTo(px, py)
                                    }
                                    close()
                                }
                                drawPath(path = path, color = color.copy(alpha = 0.20f))
                                drawPath(
                                    path = path,
                                    color = color,
                                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                                )
                            } else {
                                drawRect(
                                    color = color.copy(alpha = 0.12f),
                                    topLeft = Offset(left, top),
                                    size = Size(wBox, hBox)
                                )
                                drawRect(
                                    color = color,
                                    topLeft = Offset(left, top),
                                    size = Size(wBox, hBox),
                                    style = Stroke(width = 2.dp.toPx())
                                )
                            }
                        }
                    }
                }

                drawShapeRoi(primaryRoi, Color(0xFF22D3EE))
                if (regionMode == AnalysisRegionMode.DUAL_JOINT_ROI) {
                    drawShapeRoi(secondaryRoi, Color(0xFFFBBF24))
                }

                // Active live freehand rope drawing stroke
                if (liveRopeStroke.size >= 2) {
                    val liveColor = if (activeDrag == DragTarget.ROPE_DRAW_SECONDARY) Color(0xFFFBBF24) else Color(0xFF22D3EE)
                    val livePath = Path().apply {
                        liveRopeStroke.forEachIndexed { idx, pt ->
                            val px = pt.x * cw
                            val py = pt.y * ch
                            if (idx == 0) moveTo(px, py) else lineTo(px, py)
                        }
                    }
                    drawPath(
                        path = livePath,
                        color = liveColor,
                        style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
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
                val hintText = when {
                    activeShape == RoiShapeType.POLYGON_ROPE && regionMode == AnalysisRegionMode.DUAL_JOINT_ROI ->
                        if (ropeActiveZoneIsSecondary) "Draw closed rope loop around Zone B (Amber)"
                        else "Draw closed rope loop around Zone A (Cyan)"
                    activeShape == RoiShapeType.POLYGON_ROPE ->
                        "Draw a closed freehand rope loop around the scan area"
                    regionMode == AnalysisRegionMode.DUAL_JOINT_ROI ->
                        "Drag Zone A (Cyan) & Zone B (Amber) • Corner dot resizes"
                    else ->
                        "Drag Region • Corner dot resizes crop area"
                }
                Text(
                    text = hintText,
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
