package io.github.lengsukq.opalcast.ui

import io.github.lengsukq.opaldesk.l10n.packString

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opaldesk.window.CastDockAnchor
import io.github.lengsukq.opaldesk.window.CastDockBounds
import io.github.lengsukq.opaldesk.window.CastDockEdge
import io.github.lengsukq.opaldesk.window.CastDockGeometry
import io.github.lengsukq.opaldesk.window.CastDockPoint
import io.github.lengsukq.opaldesk.window.CastDockPreferences
import io.github.lengsukq.opaldesk.window.CastDockSize
import io.github.lengsukq.opaldesk.window.castDockDp
import io.github.lengsukq.opaldesk.window.castDockViewBounds
import io.github.lengsukq.opaldesk.window.installCastDockGesture
import kotlin.math.roundToInt

/** Compact, focusable hit target with a thinner visual when tucked to an edge. */
internal class CastDockHandle(context: Context, private val palette: OpalCastPalette) : TextView(context) {
    var edge: CastDockEdge? = null
        set(value) { if (field != value) { field = value; invalidate() } }
    private var mediaActive = false
    private val glass = OpalCastTheme.floatingBarSurface(context, palette, 99)
    private val focus = OpalCastTheme.roundedDrawable(context, palette.bgCard, 99, palette.accent, 2f)
    private val icon = CastToolbarIcon(
        CastToolbarGlyph.EXPAND, castDockDp(16), ColorStateList.valueOf(palette.inkPrimary),
    )
    private val light = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.emerald }

    init {
        contentDescription = context.packString(R.string.viewer_toolbar_handle)
        minWidth = castDockDp(48)
        minHeight = castDockDp(48)
        isFocusable = true
        setOnFocusChangeListener { _, _ -> invalidate() }
    }

    fun showMediaActive(active: Boolean) {
        if (mediaActive == active) return
        mediaActive = active
        contentDescription = if (active) context.packString(R.string.viewer_toolbar_handle) + ". " +
            context.packString(R.string.cast_edge_av_active) else context.packString(R.string.viewer_toolbar_handle)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val short = castDockDp(24)
        val inset = castDockDp(2)
        val left = if (edge == CastDockEdge.RIGHT) width - short else inset
        val right = if (edge == CastDockEdge.LEFT) short else width - inset
        val top = if (edge == CastDockEdge.BOTTOM) height - short else inset
        val bottom = if (edge == CastDockEdge.TOP) short else height - inset
        val surface = if (isFocused || isActivated) focus else glass
        surface.setBounds(left, top, right, bottom)
        surface.draw(canvas)
        val x = (left + right) / 2
        val y = (top + bottom) / 2
        val radius = icon.intrinsicWidth / 2
        val save = canvas.save()
        canvas.rotate(when (edge) {
            CastDockEdge.LEFT -> -90f
            CastDockEdge.RIGHT -> 90f
            CastDockEdge.BOTTOM -> 180f
            else -> 0f
        }, x.toFloat(), y.toFloat())
        icon.setBounds(x - radius, y - radius, x + radius, y + radius)
        icon.draw(canvas)
        canvas.restoreToCount(save)
        if (mediaActive) canvas.drawCircle(x + castDockDp(7).toFloat(), y + castDockDp(6).toFloat(),
            castDockDp(2).toFloat(), light)
    }
}

internal class CastViewerDock(
    private val root: FrameLayout,
    private val expanded: View,
    private val collapsed: CastDockHandle,
    private val grip: View,
    private val onAutoCollapse: (Long) -> Unit,
) {
    private data class Drag(val bounds: CastDockBounds, val start: CastDockPoint, val size: CastDockSize,
        var point: CastDockPoint = start, var edge: CastDockEdge? = null)

    private val prefs = CastDockPreferences(root.context)
    private var wide: Boolean? = null
    private var anchor = CastDockAnchor()
    private var dragging: Drag? = null
    val enabled: Boolean get() = prefs.snapEnabled

    init {
        fun install(view: View, surface: View) {
            view.installCastDockGesture(
                onStart = { start(surface) },
                onMove = ::move,
                onDrop = ::drop,
                onCancel = ::cancel,
            )
        }
        install(grip, expanded)
        install(collapsed, collapsed)
        listOf(root, expanded, collapsed).forEach { view ->
            view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> reflow() }
        }
    }

    fun reflow() {
        if (root.width <= 0 || root.height <= 0) return
        val bounds = castDockViewBounds(root)
        if (dragging?.bounds == bounds) return
        dragging = null
        clearPreview()
        val landscape = root.width > root.height
        if (wide != landscape) {
            wide = landscape
            anchor = prefs.read("viewer", landscape) ?: CastDockAnchor()
            if (!enabled) anchor = anchor.copy(edge = null)
        }
        position(bounds)
    }

    fun toggle() {
        prefs.snapEnabled = !enabled
        if (!enabled) anchor = anchor.copy(edge = null)
        wide?.let { prefs.write("viewer", it, anchor) }
        settle()
    }

    fun reset() {
        anchor = CastDockAnchor()
        wide?.let { prefs.reset("viewer", it) }
        settle()
    }

    fun containsPointer(x: Float, y: Float): Boolean {
        val view = if (expanded.visibility == View.VISIBLE) expanded else collapsed
        if (view.visibility != View.VISIBLE) return false
        val location = IntArray(2).also(view::getLocationInWindow)
        return x >= location[0] && x < location[0] + view.width && y >= location[1] && y < location[1] + view.height
    }

    private fun start(surface: View): Boolean {
        val bounds = castDockViewBounds(root)
        val size = CastDockSize(surface.width, surface.height)
        val point = bounds.clamp(CastDockPoint(surface.x.roundToInt(), surface.y.roundToInt()), size)
        dragging = Drag(bounds, point, size, edge = anchor.edge)
        listOf(expanded, collapsed).forEach { it.animate().cancel() }
        onAutoCollapse(60_000L)
        return true
    }

    private fun move(delta: CastDockPoint) {
        val drag = dragging ?: return
        val surface = if (expanded.visibility == View.VISIBLE) expanded else collapsed
        drag.point = drag.bounds.clamp(CastDockPoint(drag.start.x + delta.x, drag.start.y + delta.y), drag.size)
        drag.edge = if (enabled) CastDockGeometry.candidate(
            drag.bounds, drag.size, drag.point, delta, drag.edge, root.resources.displayMetrics.density,
        ) else null
        collapsed.isActivated = drag.edge != null
        collapsed.invalidate()
        grip.isSelected = drag.edge != null
        place(surface, drag.point, animate = false)
    }

    private fun drop() {
        val drag = dragging ?: return
        anchor = CastDockAnchor.at(drag.bounds, drag.size, drag.point, drag.edge)
        wide?.let { prefs.write("viewer", it, anchor) }
        settle()
    }

    private fun cancel() = settle()

    private fun settle() {
        dragging = null
        clearPreview()
        position(castDockViewBounds(root), animate = true)
        onAutoCollapse(5_000L)
    }

    private fun clearPreview() {
        collapsed.isActivated = false
        collapsed.invalidate()
        grip.isSelected = false
    }

    private fun position(bounds: CastDockBounds, animate: Boolean = false) {
        collapsed.edge = anchor.edge
        listOf(expanded, collapsed).forEach { view ->
            if (view.width <= 0 || view.height <= 0) return@forEach
            place(view, anchor.place(bounds, CastDockSize(view.width, view.height)), animate)
        }
    }

    private fun place(view: View, point: CastDockPoint, animate: Boolean) {
        val x = (point.x - view.left).toFloat()
        val y = (point.y - view.top).toFloat()
        if (animate && view.visibility == View.VISIBLE) {
            view.animate().translationX(x).translationY(y).setDuration(CastDockGeometry.SETTLE_MS).start()
        } else {
            view.translationX = x
            view.translationY = y
        }
    }
}
