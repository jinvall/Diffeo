package com.example.processing

import com.example.domain.model.AnalysisRegionMode
import com.example.domain.model.ComparisonSettings
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.NormalizedRect
import com.example.domain.model.RoiShapeType
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Rasterizes arbitrary ROI shapes (Rectangle/Crop, Circle/Ellipse, or Freehand Rope/Polygon)
 * into fast BooleanArray pixel masks and renders crisp shape outlines onto ARGB image buffers.
 */
object RoiMaskHelper {

    fun buildMaskForRect(rect: NormalizedRect, width: Int, height: Int): BooleanArray {
        val mask = BooleanArray(width * height)
        if (width <= 0 || height <= 0) return mask
        val bounds = rect.toPixelBounds(width, height)
        val invW = 1f / width.toFloat()
        val invH = 1f / height.toFloat()

        for (y in bounds.top until bounds.bottom) {
            val ny = (y + 0.5f) * invH
            val row = y * width
            for (x in bounds.left until bounds.right) {
                val nx = (x + 0.5f) * invW
                if (rect.containsNormalized(nx, ny)) {
                    mask[row + x] = true
                }
            }
        }
        return mask
    }

    fun buildCombinedMask(settings: ComparisonSettings, width: Int, height: Int): BooleanArray? {
        if (settings.regionMode == AnalysisRegionMode.FULL_FRAME) return null
        val mask = buildMaskForRect(settings.primaryRoi, width, height)
        if (settings.regionMode == AnalysisRegionMode.DUAL_JOINT_ROI) {
            val second = buildMaskForRect(settings.secondaryRoi, width, height)
            for (i in mask.indices) {
                if (second[i]) mask[i] = true
            }
        }
        return mask
    }

    fun countMaskPixels(mask: BooleanArray): Int {
        var count = 0
        for (b in mask) if (b) count++
        return count
    }

    fun computeEvaluatedPixelCount(width: Int, height: Int, settings: ComparisonSettings): Int {
        if (width <= 0 || height <= 0) return 1
        val combined = buildCombinedMask(settings, width, height) ?: return width * height
        return countMaskPixels(combined).coerceAtLeast(1)
    }

    /**
     * Simplifies a freehand touch path into a clean closed polygon with bounded vertices.
     */
    fun simplifyPolygon(rawPoints: List<NormalizedPoint>, minStep: Float = 0.015f, maxVertices: Int = 56): List<NormalizedPoint> {
        if (rawPoints.size <= 3) return rawPoints
        val kept = ArrayList<NormalizedPoint>(rawPoints.size.coerceAtMost(maxVertices))
        var last = rawPoints.first()
        kept.add(last)
        for (i in 1 until rawPoints.size) {
            val p = rawPoints[i]
            if (hypot((p.x - last.x).toDouble(), (p.y - last.y).toDouble()) >= minStep) {
                kept.add(p)
                last = p
            }
        }
        if (kept.size <= maxVertices) return kept
        val stride = (kept.size.toFloat() / maxVertices.toFloat()).coerceAtLeast(1f)
        val decimated = ArrayList<NormalizedPoint>(maxVertices)
        var cursor = 0f
        while (cursor.toInt() < kept.size && decimated.size < maxVertices) {
            decimated.add(kept[cursor.toInt()])
            cursor += stride
        }
        return decimated
    }

    fun drawSettingsShapeBorders(
        pixels: IntArray,
        width: Int,
        height: Int,
        settings: ComparisonSettings
    ) {
        if (settings.regionMode == AnalysisRegionMode.FULL_FRAME) return
        drawShapeOutline(pixels, width, height, settings.primaryRoi, 0xFF22D3EE.toInt())
        if (settings.regionMode == AnalysisRegionMode.DUAL_JOINT_ROI) {
            drawShapeOutline(pixels, width, height, settings.secondaryRoi, 0xFFFBBF24.toInt())
        }
    }

    fun drawShapeOutline(
        pixels: IntArray,
        width: Int,
        height: Int,
        rect: NormalizedRect,
        color: Int
    ) {
        if (width <= 1 || height <= 1) return
        when (rect.shapeType) {
            RoiShapeType.RECTANGLE -> {
                PixelDiffEngine.drawRoiBorders(
                    pixels = pixels,
                    width = width,
                    height = height,
                    primaryRoi = if (color == 0xFF22D3EE.toInt()) rect.toPixelBounds(width, height) else null,
                    secondaryRoi = if (color != 0xFF22D3EE.toInt()) rect.toPixelBounds(width, height) else null
                )
            }
            RoiShapeType.ELLIPSE -> {
                val cx = ((rect.left + rect.right) * 0.5f) * width
                val cy = ((rect.top + rect.bottom) * 0.5f) * height
                val rx = (((rect.right - rect.left) * 0.5f) * width).coerceAtLeast(2f)
                val ry = (((rect.bottom - rect.top) * 0.5f) * height).coerceAtLeast(2f)
                val steps = ((max(rx, ry) * 6.5f).roundToInt()).coerceIn(72, 720)
                var prevX = (cx + rx).roundToInt()
                var prevY = cy.roundToInt()
                for (i in 1..steps) {
                    val theta = (2.0 * Math.PI * i) / steps
                    val nx = (cx + rx * cos(theta)).roundToInt()
                    val ny = (cy + ry * sin(theta)).roundToInt()
                    drawThickLine(pixels, width, height, prevX, prevY, nx, ny, color)
                    prevX = nx
                    prevY = ny
                }
            }
            RoiShapeType.POLYGON_ROPE -> {
                val pts = rect.polygonPoints
                if (pts.size < 3) {
                    drawShapeOutline(pixels, width, height, rect.copy(shapeType = RoiShapeType.RECTANGLE), color)
                    return
                }
                for (i in pts.indices) {
                    val p0 = pts[i]
                    val p1 = pts[(i + 1) % pts.size]
                    val x0 = (p0.x * width).roundToInt()
                    val y0 = (p0.y * height).roundToInt()
                    val x1 = (p1.x * width).roundToInt()
                    val y1 = (p1.y * height).roundToInt()
                    drawThickLine(pixels, width, height, x0, y0, x1, y1, color)
                }
            }
        }
    }

    private fun drawThickLine(
        pixels: IntArray,
        w: Int,
        h: Int,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        color: Int
    ) {
        val dx = x1 - x0
        val dy = y1 - y0
        val steps = max(abs(dx), abs(dy)).coerceAtLeast(1)
        for (s in 0..steps) {
            val t = s.toFloat() / steps.toFloat()
            val px = (x0 + dx * t).roundToInt()
            val py = (y0 + dy * t).roundToInt()
            for (oy in 0..1) {
                for (ox in 0..1) {
                    val tx = (px + ox).coerceIn(0, w - 1)
                    val ty = (py + oy).coerceIn(0, h - 1)
                    pixels[ty * w + tx] = color
                }
            }
        }
    }
}
