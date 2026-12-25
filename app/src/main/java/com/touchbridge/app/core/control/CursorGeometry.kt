package com.touchbridge.app.core.control

import com.touchbridge.app.core.connectivity.RemoteSwipeDirection
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Receiver display geometry and system-bar / cutout insets in physical pixels.
 */
data class DisplayInsetsBounds(
    val widthPx: Int,
    val heightPx: Int,
    val insetLeftPx: Int = 0,
    val insetTopPx: Int = 0,
    val insetRightPx: Int = 0,
    val insetBottomPx: Int = 0,
) {
    val usableLeftPx: Float
        get() = insetLeftPx.coerceIn(0, (widthPx - 1).coerceAtLeast(0)).toFloat()

    val usableTopPx: Float
        get() = insetTopPx.coerceIn(0, (heightPx - 1).coerceAtLeast(0)).toFloat()

    val usableRightPx: Float
        get() = (widthPx - insetRightPx.coerceAtLeast(0) - 1)
            .coerceAtLeast(usableLeftPx.roundToInt())
            .toFloat()

    val usableBottomPx: Float
        get() = (heightPx - insetBottomPx.coerceAtLeast(0) - 1)
            .coerceAtLeast(usableTopPx.roundToInt())
            .toFloat()

    val usableWidthPx: Float
        get() = (usableRightPx - usableLeftPx).coerceAtLeast(1f)

    val usableHeightPx: Float
        get() = (usableBottomPx - usableTopPx).coerceAtLeast(1f)

    val centerX: Float
        get() = (usableLeftPx + usableRightPx) / 2f

    val centerY: Float
        get() = (usableTopPx + usableBottomPx) / 2f
}

data class CursorPoint(
    val x: Float,
    val y: Float,
)

data class GestureSegmentPoints(
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
)

/**
 * Pure geometry helpers for inset-aware cursor positioning, hotspot alignment,
 * orientation re-clamping, and edge-safe scroll/swipe path calculation.
 */
object CursorGeometry {

    const val DEFAULT_HOTSPOT_FRACTION_X = 0.22f
    const val DEFAULT_HOTSPOT_FRACTION_Y = 0.20f

    fun clampHotspot(
        x: Float,
        y: Float,
        bounds: DisplayInsetsBounds,
    ): CursorPoint {
        if (bounds.widthPx <= 0 || bounds.heightPx <= 0) {
            return CursorPoint(0f, 0f)
        }
        val safeX = if (x.isFinite()) x.coerceIn(bounds.usableLeftPx, bounds.usableRightPx) else bounds.centerX
        val safeY = if (y.isFinite()) y.coerceIn(bounds.usableTopPx, bounds.usableBottomPx) else bounds.centerY
        return CursorPoint(safeX, safeY)
    }

    fun applyNormalizedDelta(
        currentX: Float,
        currentY: Float,
        dxNorm: Float,
        dyNorm: Float,
        bounds: DisplayInsetsBounds,
        sensitivityMultiplier: Float = 1.0f,
    ): CursorPoint {
        val baseSpan = min(bounds.usableWidthPx, bounds.usableHeightPx).coerceAtLeast(1f)
        val scale = sensitivityMultiplier.coerceIn(0.25f, 4.0f)
        val dxPx = (if (dxNorm.isFinite()) dxNorm else 0f) * baseSpan * scale
        val dyPx = (if (dyNorm.isFinite()) dyNorm else 0f) * baseSpan * scale
        return clampHotspot(currentX + dxPx, currentY + dyPx, bounds)
    }

    fun normalizeHotspot(
        x: Float,
        y: Float,
        bounds: DisplayInsetsBounds,
    ): CursorPoint {
        val clamped = clampHotspot(x, y, bounds)
        val nx = ((clamped.x - bounds.usableLeftPx) / bounds.usableWidthPx).coerceIn(0f, 1f)
        val ny = ((clamped.y - bounds.usableTopPx) / bounds.usableHeightPx).coerceIn(0f, 1f)
        return CursorPoint(nx, ny)
    }

    /**
     * Remaps normalized (0..1) cursor position back onto new display bounds after orientation changes.
     */
    fun denormalizeHotspot(
        normX: Float,
        normY: Float,
        bounds: DisplayInsetsBounds,
    ): CursorPoint {
        val safeNx = if (normX.isFinite()) normX.coerceIn(0f, 1f) else 0.5f
        val safeNy = if (normY.isFinite()) normY.coerceIn(0f, 1f) else 0.5f
        val x = bounds.usableLeftPx + safeNx * bounds.usableWidthPx
        val y = bounds.usableTopPx + safeNy * bounds.usableHeightPx
        return clampHotspot(x, y, bounds)
    }

    fun computeOverlayTopLeft(
        hotspotX: Float,
        hotspotY: Float,
        bounds: DisplayInsetsBounds,
        cursorSizePx: Int,
        hotspotFractionX: Float = DEFAULT_HOTSPOT_FRACTION_X,
        hotspotFractionY: Float = DEFAULT_HOTSPOT_FRACTION_Y,
    ): CursorPoint {
        val clampedHotspot = clampHotspot(hotspotX, hotspotY, bounds)
        val offsetX = cursorSizePx * hotspotFractionX
        val offsetY = cursorSizePx * hotspotFractionY
        val maxLeft = (bounds.widthPx - cursorSizePx).coerceAtLeast(0).toFloat()
        val maxTop = (bounds.heightPx - cursorSizePx).coerceAtLeast(0).toFloat()
        return CursorPoint(
            x = (clampedHotspot.x - offsetX).coerceIn(0f, maxLeft),
            y = (clampedHotspot.y - offsetY).coerceIn(0f, maxTop),
        )
    }

    fun computeSwipeEndpoints(
        anchorX: Float,
        anchorY: Float,
        direction: RemoteSwipeDirection,
        bounds: DisplayInsetsBounds,
    ): GestureSegmentPoints {
        val safeBounds = shrinkForEdgeSafety(bounds)
        val start = clampHotspot(anchorX, anchorY, safeBounds)
        val spanH = safeBounds.usableWidthPx * 0.42f
        val spanV = safeBounds.usableHeightPx * 0.42f
        val cx = start.x
        val cy = start.y
        return when (direction) {
            RemoteSwipeDirection.UP -> {
                val endY = (cy - spanV).coerceAtLeast(safeBounds.usableTopPx)
                val startY = if (cy - endY < 100f) (endY + spanV).coerceAtMost(safeBounds.usableBottomPx) else cy
                GestureSegmentPoints(cx, startY, cx, endY)
            }
            RemoteSwipeDirection.DOWN -> {
                val endY = (cy + spanV).coerceAtMost(safeBounds.usableBottomPx)
                val startY = if (endY - cy < 100f) (endY - spanV).coerceAtLeast(safeBounds.usableTopPx) else cy
                GestureSegmentPoints(cx, startY, cx, endY)
            }
            RemoteSwipeDirection.LEFT -> {
                val endX = (cx - spanH).coerceAtLeast(safeBounds.usableLeftPx)
                val startX = if (cx - endX < 100f) (endX + spanH).coerceAtMost(safeBounds.usableRightPx) else cx
                GestureSegmentPoints(startX, cy, endX, cy)
            }
            RemoteSwipeDirection.RIGHT -> {
                val endX = (cx + spanH).coerceAtMost(safeBounds.usableRightPx)
                val startX = if (endX - cx < 100f) (endX - spanH).coerceAtLeast(safeBounds.usableLeftPx) else cx
                GestureSegmentPoints(startX, cy, endX, cy)
            }
        }
    }

    fun computeScrollEndpoints(
        anchorX: Float,
        anchorY: Float,
        scrollDxNorm: Float,
        scrollDyNorm: Float,
        bounds: DisplayInsetsBounds,
    ): GestureSegmentPoints {
        val safeBounds = shrinkForEdgeSafety(bounds)
        val base = clampHotspot(anchorX, anchorY, safeBounds)
        val spanX = safeBounds.usableWidthPx * 0.45f
        val spanY = safeBounds.usableHeightPx * 0.45f
        val dxPx = (if (scrollDxNorm.isFinite()) scrollDxNorm.coerceIn(-1f, 1f) else 0f) * spanX
        val dyPx = (if (scrollDyNorm.isFinite()) scrollDyNorm.coerceIn(-1f, 1f) else 0f) * spanY

        val clampedEnd = clampHotspot(base.x + dxPx, base.y + dyPx, safeBounds)
        // If anchor sits near an edge, shift start inward so desired scroll magnitude isn't crushed to zero.
        val actualDx = clampedEnd.x - base.x
        val actualDy = clampedEnd.y - base.y
        val adjustedStartX = if (kotlin.math.abs(dxPx) > kotlin.math.abs(actualDx) + 4f) {
            (clampedEnd.x - dxPx).coerceIn(safeBounds.usableLeftPx, safeBounds.usableRightPx)
        } else {
            base.x
        }
        val adjustedStartY = if (kotlin.math.abs(dyPx) > kotlin.math.abs(actualDy) + 4f) {
            (clampedEnd.y - dyPx).coerceIn(safeBounds.usableTopPx, safeBounds.usableBottomPx)
        } else {
            base.y
        }
        return GestureSegmentPoints(adjustedStartX, adjustedStartY, clampedEnd.x, clampedEnd.y)
    }

    private fun shrinkForEdgeSafety(bounds: DisplayInsetsBounds): DisplayInsetsBounds {
        val marginX = (bounds.widthPx * 0.06f).roundToInt().coerceAtLeast(24)
        val marginY = (bounds.heightPx * 0.04f).roundToInt().coerceAtLeast(24)
        val maxLeft = (bounds.widthPx / 3).coerceAtLeast(0)
        val maxTop = (bounds.heightPx / 3).coerceAtLeast(0)
        return DisplayInsetsBounds(
            widthPx = bounds.widthPx,
            heightPx = bounds.heightPx,
            insetLeftPx = maxOf(bounds.insetLeftPx, marginX).coerceAtMost(maxLeft),
            insetTopPx = maxOf(bounds.insetTopPx, marginY).coerceAtMost(maxTop),
            insetRightPx = maxOf(bounds.insetRightPx, marginX).coerceAtMost(maxLeft),
            insetBottomPx = maxOf(bounds.insetBottomPx, marginY).coerceAtMost(maxTop),
        )
    }
}
