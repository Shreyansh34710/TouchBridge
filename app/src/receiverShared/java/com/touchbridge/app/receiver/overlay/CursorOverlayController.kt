package com.touchbridge.app.receiver.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.graphics.toColorInt
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.TextView
import com.touchbridge.app.core.control.CursorGeometry
import com.touchbridge.app.core.control.DisplayInsetsBounds

data class CursorCoordinates(
    val x: Float,
    val y: Float,
)

sealed interface OverlayOperationResult {
    data class Success(val x: Float, val y: Float, val message: String) : OverlayOperationResult
    data class Failure(val reason: String) : OverlayOperationResult
}

/**
 * Pure helper to clamp overlay coordinates within valid display bounds.
 */
fun clampCursorCoordinates(
    x: Float,
    y: Float,
    displayWidthPx: Int,
    displayHeightPx: Int,
    cursorSizePx: Int,
): CursorCoordinates {
    val maxX = (displayWidthPx - cursorSizePx).coerceAtLeast(0).toFloat()
    val maxY = (displayHeightPx - cursorSizePx).coerceAtLeast(0).toFloat()
    val safeX = if (x.isFinite()) x.coerceIn(0f, maxX) else 0f
    val safeY = if (y.isFinite()) y.coerceIn(0f, maxY) else 0f
    return CursorCoordinates(safeX, safeY)
}

/**
 * Renders a non-touchable Accessibility overlay cursor using TYPE_ACCESSIBILITY_OVERLAY.
 * Requires no SYSTEM_ALERT_WINDOW permission and never intercepts touch events.
 */
class CursorOverlayController(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = context.resources.displayMetrics.density
    private val cursorSizePx = (CURSOR_SIZE_DP * density).toInt().coerceAtLeast(48)

    private var cursorView: CursorPointerView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var bannerView: TextView? = null

    var isVisible: Boolean = false
        private set

    var currentX: Float = 0f
        private set

    var currentY: Float = 0f
        private set

    var hotspotX: Float = 0f
        private set

    var hotspotY: Float = 0f
        private set

    fun currentDisplayBounds(): DisplayInsetsBounds = getDisplayInsetsBounds()

    fun normalizedHotspot(): Pair<Float, Float> {
        val b = getDisplayInsetsBounds()
        val p = CursorGeometry.normalizeHotspot(hotspotX, hotspotY, b)
        return p.x to p.y
    }

    fun showRemoteCursorCentered(): OverlayOperationResult {
        val bounds = getDisplayInsetsBounds()
        return showHotspotAt(bounds.centerX, bounds.centerY, bounds)
    }

    fun moveHotspotByNormalizedDelta(dxNorm: Float, dyNorm: Float): OverlayOperationResult {
        val bounds = getDisplayInsetsBounds()
        val curX = if (isVisible) hotspotX else bounds.centerX
        val curY = if (isVisible) hotspotY else bounds.centerY
        val next = CursorGeometry.applyNormalizedDelta(curX, curY, dxNorm, dyNorm, bounds)
        return showHotspotAt(next.x, next.y, bounds)
    }

    fun showHotspotAtNormalized(xNorm: Float, yNorm: Float): OverlayOperationResult {
        val bounds = getDisplayInsetsBounds()
        val target = CursorGeometry.denormalizeHotspot(
            xNorm.coerceIn(0f, 1f),
            yNorm.coerceIn(0f, 1f),
            bounds,
        )
        return showHotspotAt(target.x, target.y, bounds)
    }

    fun reclampAfterConfigurationChange(): OverlayOperationResult? {
        if (!isVisible) return null
        val oldNormX = if (hotspotX > 0f || currentX > 0f) lastNormX else 0.5f
        val oldNormY = if (hotspotY > 0f || currentY > 0f) lastNormY else 0.5f
        val bounds = getDisplayInsetsBounds()
        val remapped = CursorGeometry.denormalizeHotspot(oldNormX, oldNormY, bounds)
        return showHotspotAt(remapped.x, remapped.y, bounds)
    }

    private var lastNormX: Float = 0.5f
    private var lastNormY: Float = 0.5f

    fun setActiveControlBanner(controllerName: String?) {
        val label = controllerName?.trim()?.takeIf { it.isNotEmpty() }
        if (label == null) {
            hideActiveControlBanner()
            return
        }
        try {
            val text = "TouchBridge Control Active: $label"
            val existing = bannerView
            if (existing == null) {
                val tv = TextView(context).apply {
                    this.text = text
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor("#FFFFFF".toColorInt())
                    setBackgroundColor("#D96941C6".toColorInt())
                    val padH = (12f * density).toInt()
                    val padV = (5f * density).toInt()
                    setPadding(padH, padV, padH, padV)
                }
                val topInset = getDisplayInsetsBounds().insetTopPx
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = (topInset + (6f * density).toInt()).coerceAtLeast(12)
                }
                windowManager.addView(tv, params)
                bannerView = tv
            } else {
                existing.text = text
            }
        } catch (_: Throwable) {
            hideActiveControlBanner()
        }
    }

    fun hideActiveControlBanner() {
        val view = bannerView ?: return
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: Throwable) {
        }
        bannerView = null
    }

    fun showCentered(): OverlayOperationResult {
        val (displayW, displayH) = getDisplayBoundsPx()
        val centerX = (displayW - cursorSizePx) / 2f
        val centerY = (displayH - cursorSizePx) / 2f
        return showAt(centerX, centerY)
    }

    private fun showHotspotAt(
        targetHotspotX: Float,
        targetHotspotY: Float,
        bounds: DisplayInsetsBounds = getDisplayInsetsBounds(),
    ): OverlayOperationResult {
        val clampedHotspot = CursorGeometry.clampHotspot(targetHotspotX, targetHotspotY, bounds)
        val topLeft = CursorGeometry.computeOverlayTopLeft(
            hotspotX = clampedHotspot.x,
            hotspotY = clampedHotspot.y,
            bounds = bounds,
            cursorSizePx = cursorSizePx,
        )
        return applyTopLeftWindowPosition(
            topLeftX = topLeft.x,
            topLeftY = topLeft.y,
            resolvedHotspotX = clampedHotspot.x,
            resolvedHotspotY = clampedHotspot.y,
            bounds = bounds,
        )
    }

    fun showAt(x: Float, y: Float): OverlayOperationResult {
        val bounds = getDisplayInsetsBounds()
        val clamped = clampCursorCoordinates(x, y, bounds.widthPx, bounds.heightPx, cursorSizePx)
        val hsX = (clamped.x + cursorSizePx * CursorGeometry.DEFAULT_HOTSPOT_FRACTION_X)
            .coerceIn(bounds.usableLeftPx, bounds.usableRightPx)
        val hsY = (clamped.y + cursorSizePx * CursorGeometry.DEFAULT_HOTSPOT_FRACTION_Y)
            .coerceIn(bounds.usableTopPx, bounds.usableBottomPx)
        return applyTopLeftWindowPosition(clamped.x, clamped.y, hsX, hsY, bounds)
    }

    private fun applyTopLeftWindowPosition(
        topLeftX: Float,
        topLeftY: Float,
        resolvedHotspotX: Float,
        resolvedHotspotY: Float,
        bounds: DisplayInsetsBounds,
    ): OverlayOperationResult {
        return try {
            if (cursorView == null) {
                val view = CursorPointerView(context)
                val params = WindowManager.LayoutParams(
                    cursorSizePx,
                    cursorSizePx,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    this.x = topLeftX.toInt()
                    this.y = topLeftY.toInt()
                }
                windowManager.addView(view, params)
                cursorView = view
                layoutParams = params
            } else {
                val params = layoutParams ?: return OverlayOperationResult.Failure("Overlay layout params missing.")
                params.x = topLeftX.toInt()
                params.y = topLeftY.toInt()
                windowManager.updateViewLayout(cursorView, params)
            }

            currentX = topLeftX
            currentY = topLeftY
            hotspotX = resolvedHotspotX
            hotspotY = resolvedHotspotY
            val norm = CursorGeometry.normalizeHotspot(hotspotX, hotspotY, bounds)
            lastNormX = norm.x
            lastNormY = norm.y
            isVisible = true
            OverlayOperationResult.Success(
                x = currentX,
                y = currentY,
                message = "Non-touchable cursor overlay active at (${hotspotX.toInt()}, ${hotspotY.toInt()}).",
            )
        } catch (t: Throwable) {
            isVisible = false
            cursorView = null
            layoutParams = null
            OverlayOperationResult.Failure("${t.javaClass.simpleName}: ${t.message ?: "Failed to attach overlay."}")
        }
    }

    fun nudge(dxPx: Float, dyPx: Float): OverlayOperationResult {
        if (!isVisible) {
            return OverlayOperationResult.Failure("Show the cursor overlay before moving it.")
        }
        return showAt(currentX + dxPx, currentY + dyPx)
    }

    fun hide(): OverlayOperationResult {
        hideActiveControlBanner()
        val view = cursorView
        if (view != null) {
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Throwable) {
                // View may already be detached during service teardown.
            }
        }
        cursorView = null
        layoutParams = null
        isVisible = false
        return OverlayOperationResult.Success(currentX, currentY, "Cursor overlay hidden.")
    }

    private fun getDisplayInsetsBounds(): DisplayInsetsBounds {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val b = metrics.bounds
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            DisplayInsetsBounds(
                widthPx = b.width(),
                heightPx = b.height(),
                insetLeftPx = insets.left,
                insetTopPx = insets.top,
                insetRightPx = insets.right,
                insetBottomPx = insets.bottom,
            )
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            DisplayInsetsBounds(
                widthPx = metrics.widthPixels,
                heightPx = metrics.heightPixels,
            )
        }
    }

    private fun getDisplayBoundsPx(): Pair<Int, Int> {
        val b = getDisplayInsetsBounds()
        return b.widthPx to b.heightPx
    }

    private class CursorPointerView(context: Context) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#B59AFF".toColorInt()
            style = Paint.Style.FILL
        }

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#101014".toColorInt()
            style = Paint.Style.STROKE
            strokeWidth = 3f * context.resources.displayMetrics.density
            strokeJoin = Paint.Join.ROUND
        }

        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#4ADE80".toColorInt()
            style = Paint.Style.STROKE
            strokeWidth = 2f * context.resources.displayMetrics.density
        }

        private val pointerPath = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            // Subtle target halo around pointer tip so visibility is clear on light & dark apps.
            canvas.drawCircle(w * 0.22f, h * 0.20f, w * 0.14f, ringPaint)

            pointerPath.reset()
            pointerPath.moveTo(w * 0.20f, h * 0.16f)
            pointerPath.lineTo(w * 0.20f, h * 0.82f)
            pointerPath.lineTo(w * 0.40f, h * 0.64f)
            pointerPath.lineTo(w * 0.56f, h * 0.90f)
            pointerPath.lineTo(w * 0.68f, h * 0.84f)
            pointerPath.lineTo(w * 0.52f, h * 0.58f)
            pointerPath.lineTo(w * 0.78f, h * 0.58f)
            pointerPath.close()

            canvas.drawPath(pointerPath, fillPaint)
            canvas.drawPath(pointerPath, strokePaint)
        }
    }

    companion object {
        private const val CURSOR_SIZE_DP = 36f
    }
}
