package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.WindowRect
import kotlin.math.roundToInt

internal enum class MultitaskPreset {
    AUTO, LEFT, RIGHT, TOP, DUAL, GRID4, GRID6, TWIN, TWIN_LEFT, GRID4_RIGHT, GRID6_RIGHT;

    val isTwin: Boolean get() = this == TWIN || this == TWIN_LEFT
    val railOnRight: Boolean get() = this == RIGHT || this == TWIN || this == GRID4_RIGHT || this == GRID6_RIGHT
    val isGrid4: Boolean get() = this == GRID4 || this == GRID4_RIGHT
    val isGrid6: Boolean get() = this == GRID6 || this == GRID6_RIGHT
    val isGrid: Boolean get() = isGrid4 || isGrid6
}

/** Positions in the root canvas, in pixels. Both composition and hit testing use this exact plan. */
internal data class MultitaskLayout(
    val toolbar: WindowRect,
    val main: WindowRect,
    val slots: Map<Int, WindowRect>,
    val order: List<Int>,
    val page: Int,
    val pages: Int,
    val horizontalRail: Boolean,
    val preset: MultitaskPreset = MultitaskPreset.LEFT,
    val newAppRail: WindowRect? = null,
    val focusedMainId: Int? = null,
) {
    val mainIds: List<Int> get() = order.take(if (preset.isTwin) 2 else 1)
    val primary: Int? get() = focusedMainId?.takeIf { it in mainIds } ?: mainIds.firstOrNull()
    fun isMain(id: Int): Boolean = id in mainIds

    /** Re-enter from the rail edge, never by flying across from a hidden DeX frame. */
    fun parkedOrigin(): WindowRect {
        val sample = slots.entries.firstOrNull { it.key !in mainIds }?.value ?: toolbar
        return if (horizontalRail || slots.size <= 1) sample.copy(top = -sample.height, bottom = 0)
        else if (preset.railOnRight) sample.copy(left = toolbar.right, right = toolbar.right + sample.width)
        else sample.copy(left = -sample.width, right = 0)
    }

    /** New shortcuts can also target the empty main area before any app is running. */
    fun launchTarget(point: Offset): Int? {
        if (!point.x.isFinite() || !point.y.isFinite()) return null
        if (newAppRail?.let { point.x >= it.left && point.x < it.right && point.y >= it.top && point.y < it.bottom } == true)
            return NEW_RAIL_TARGET
        if (point.x >= main.left && point.x < main.right && point.y >= main.top && point.y < main.bottom)
            return order.firstOrNull() ?: 0
        return slots.entries.firstOrNull { (_, r) ->
            point.x >= r.left && point.x < r.right && point.y >= r.top && point.y < r.bottom
        }?.key
    }

    companion object {
        const val NEW_RAIL_TARGET = -2
    }

    fun dropTarget(source: Int, point: Offset): Int? {
        if (source !in slots || !point.x.isFinite() || !point.y.isFinite()) return null
        return slots.entries.firstOrNull { (id, r) ->
            id != source && point.x >= r.left && point.x < r.right && point.y >= r.top && point.y < r.bottom
        }?.key
    }

    fun drop(source: Int, point: Offset): MultitaskDrop? {
        val target = dropTarget(source, point) ?: return null
        if (preset.isTwin && mainIds.size == 2) {
            val sourceMain = isMain(source)
            val targetMain = isMain(target)
            if (sourceMain && targetMain) return MultitaskDrop.Reorder(order.toMutableList().apply {
                val a = indexOf(source); val b = indexOf(target)
                this[a] = target; this[b] = source
            })
            if (sourceMain != targetMain) return MultitaskDrop.Activate(
                if (sourceMain) target else source, mainIds.indexOf(if (sourceMain) source else target))
        }
        // The daemon owns focus. Do not move either card until focus has actually changed.
        if (source == primary || target == primary) return MultitaskDrop.Activate(if (target == primary) source else target)
        val updated = order.toMutableList()
        val destination = updated.indexOf(target)
        updated.remove(source)
        updated.add(destination, source)
        return MultitaskDrop.Reorder(updated)
    }
}

internal sealed interface MultitaskDrop {
    data class Activate(val id: Int, val mainIndex: Int? = null) : MultitaskDrop
    data class Reorder(val order: List<Int>) : MultitaskDrop
}

internal object MultitaskLayoutPolicy {
    /** Whole source is visible at all times; preserve proportions, never take a center crop. */
    fun contentFit(sourceWidth: Int, sourceHeight: Int, slotWidth: Int, slotHeight: Int): Pair<Int, Int> {
        val w = slotWidth.coerceAtLeast(1)
        val h = slotHeight.coerceAtLeast(1)
        val sw = sourceWidth.coerceAtLeast(1)
        val sh = sourceHeight.coerceAtLeast(1)
        return if (sw.toLong() * h >= sh.toLong() * w)
            w to (w.toDouble() * sh / sw).roundToInt().coerceIn(1, h)
        else (h.toDouble() * sw / sh).roundToInt().coerceIn(1, w) to h
    }

    fun availablePresets(widthDp: Float, heightDp: Float): List<MultitaskPreset> = buildList {
        add(MultitaskPreset.AUTO)
        add(MultitaskPreset.LEFT)
        if (widthDp >= 350f) add(MultitaskPreset.RIGHT)
        if (widthDp >= 600f) {
            if (heightDp >= 260f) {
                add(MultitaskPreset.TOP)
                add(MultitaskPreset.TWIN_LEFT)
                add(MultitaskPreset.TWIN)
            }
            if (widthDp >= 760f) add(MultitaskPreset.DUAL)
            if (heightDp >= 200f) {
                add(MultitaskPreset.GRID4)
                add(MultitaskPreset.GRID4_RIGHT)
            }
            if (heightDp >= 300f) {
                add(MultitaskPreset.GRID6)
                add(MultitaskPreset.GRID6_RIGHT)
            }
        }
    }

    /** Preserve explicit ordering even when z-order changes; swap only the incoming and outgoing tasks. */
    fun reconcile(previous: List<Int>, scene: CompositorScene, holdPrimary: Int? = null): List<Int> {
        val visible = scene.visibleWindows.asReversed().map { it.windowId }
        val focus = holdPrimary?.takeIf { it in visible } ?: scene.focusedWindow?.windowId ?: return emptyList()
        val kept = previous.distinct().filterTo(mutableListOf()) { it in visible }
        val at = kept.indexOf(focus)
        if (at < 0) kept.add(0, focus)
        else if (at > 0) {
            kept[at] = kept[0]
            kept[0] = focus
        }
        return kept + visible.filterNot { it in kept }
    }

    /** Two independent interactive main panes: focusing either never swaps their positions. */
    fun reconcileTwin(previous: List<Int>, scene: CompositorScene, lastMain: Int?,
        holdPrimary: Int? = null, requested: MultitaskDrop.Activate? = null): List<Int> {
        val visible = scene.visibleWindows.asReversed().map { it.windowId }
        val focus = holdPrimary?.takeIf { it in visible } ?: scene.focusedWindow?.windowId ?: return emptyList()
        val kept = previous.distinct().filterTo(mutableListOf()) { it in visible }
        if (visible.size >= 2 && previous.size >= 2) {
            val left = previous[0].takeIf { it in visible }
            val right = previous[1].takeIf { it in visible }
            if ((left == null) != (right == null)) {
                // If one main app closes, do not slide the surviving app to the other side.
                val survivor = left ?: right!!
                val replacement = focus.takeIf { it != survivor } ?: kept.firstOrNull { it != survivor }
                    ?: visible.first { it != survivor }
                val mains = listOf(left ?: replacement, right ?: replacement)
                return mains + kept.filterNot { it in mains } + visible.filterNot { it in mains || it in kept }
            }
        }
        val originalCount = kept.size
        // Keep the two existing panes stable, and fill a vacant second pane before replacing either.
        val at = kept.indexOf(focus)
        if (at < 0 && originalCount < 2) kept.add(focus)
        else if (at >= 2 || at < 0) {
            val slot = requested?.takeIf { it.id == focus }?.mainIndex?.takeIf { it in 0..1 }
                ?: kept.indexOf(lastMain).takeIf { it in 0..1 } ?: 1
            if (at >= 2) {
                val displaced = kept[slot]
                kept[slot] = focus
                kept[at] = displaced
            } else {
                val displaced = kept[slot]
                kept[slot] = focus
                kept.add(2, displaced)
            }
        }
        return kept + visible.filterNot { it in kept }
    }

    fun insertLaunchedApp(order: List<Int>, id: Int, target: Int, mainCount: Int = 1): List<Int> {
        val next = order.filterNot { it == id }.toMutableList()
        val at = next.indexOf(target)
        next.add(if (target == MultitaskLayout.NEW_RAIL_TARGET && next.isNotEmpty()) mainCount.coerceAtMost(next.size) else if (at > 0) at else 0, id)
        return next
    }

    fun plan(
        canvasW: Int, canvasH: Int, density: Float, topInsetDp: Float,
        order: List<Int>, requestedPage: Int, requestedPreset: MultitaskPreset = MultitaskPreset.AUTO,
        focusedMainId: Int? = null,
    ): MultitaskLayout? {
        if (canvasW < 4 || canvasH < 8 || !density.isFinite() || density <= 0f || !topInsetDp.isFinite()) return null
        fun px(dp: Float) = (dp * density).roundToInt().coerceAtLeast(1)
        val top = (topInsetDp * density).roundToInt().coerceAtLeast(0)
        val availableHeight = canvasH - top
        if (availableHeight < 3) return null
        // One contiguous docked workspace: the toolbar and panes share exact pixel boundaries.
        val barHeight = minOf(px(if (availableHeight / density < 290f) 48f else 88f), availableHeight / 2)
        val bar = WindowRect(0, top, canvasW, top + barHeight)
        val body = WindowRect(0, bar.bottom, canvasW, canvasH)
        val narrow = body.width < px(350f)
        val eligible = availablePresets(body.width / density, body.height / density)
        val preset = when {
            narrow -> if (body.height >= px(300f)) MultitaskPreset.TOP else MultitaskPreset.LEFT
            body.width < px(600f) -> if (requestedPreset.railOnRight) MultitaskPreset.RIGHT else MultitaskPreset.LEFT
            requestedPreset == MultitaskPreset.DUAL && order.size < 3 -> MultitaskPreset.LEFT
            requestedPreset.isGrid6 && requestedPreset !in eligible && MultitaskPreset.GRID4 in eligible ->
                if (requestedPreset.railOnRight) MultitaskPreset.GRID4_RIGHT else MultitaskPreset.GRID4
            requestedPreset != MultitaskPreset.AUTO && requestedPreset in eligible -> requestedPreset
            else -> MultitaskPreset.LEFT
        }
        if (preset.isTwin) return planTwin(bar, body, density, order, requestedPage, focusedMainId, preset)
        val horizontal = preset == MultitaskPreset.TOP
        val length = if (horizontal) body.width else body.height
        val capacity = when {
            preset.isGrid4 -> 4
            preset.isGrid6 -> 6
            horizontal -> (length / px(80f)).coerceAtMost(3)
            body.width < px(350f) || body.height < px(92f) -> 0
            else -> (length / px(94f)).coerceAtMost(3)
        }
        val breadth = if (horizontal) minOf(px(116f), body.height / 4)
            else (body.width * if (preset.isGrid) .38f else if (canvasW > canvasH) .213f else .25f).roundToInt().coerceIn(1, body.width - 1)
        if (capacity == 0 || order.size <= 1) {
            // With just one app, dragging a fresh shortcut can reveal the future side rail.
            // Use exactly the same width and side the next real two-app layout will use.
            val newRail = if (capacity == 0 || order.size != 1 || breadth <= 0) null else when (preset) {
                MultitaskPreset.TOP -> body.copy(bottom = body.top + breadth)
                MultitaskPreset.RIGHT, MultitaskPreset.GRID4_RIGHT, MultitaskPreset.GRID6_RIGHT -> body.copy(left = body.right - breadth)
                else -> body.copy(right = body.left + breadth)
            }
            return MultitaskLayout(bar, body, order.firstOrNull()?.let { mapOf(it to body) }.orEmpty(),
                order, 0, 1, horizontal, preset, newRail)
        }
        val pages = (order.size - 2) / capacity + 1
        val page = requestedPage.coerceIn(0, pages - 1)
        val railIds = order.drop(1 + page * capacity).take(capacity)
        val actualPreset = if (preset == MultitaskPreset.DUAL && railIds.size < 2) MultitaskPreset.LEFT else preset
        val main = when (actualPreset) {
            MultitaskPreset.TOP -> body.copy(top = body.top + breadth)
            MultitaskPreset.RIGHT, MultitaskPreset.GRID4_RIGHT, MultitaskPreset.GRID6_RIGHT -> body.copy(right = body.right - breadth)
            MultitaskPreset.DUAL -> body.copy(left = body.left + breadth, right = body.right - breadth)
            else -> body.copy(left = body.left + breadth)
        }
        val slots = linkedMapOf(order.first() to main)
        // Distribute remainder pixels exactly; no center gaps, shadows or exposed wallpaper.
        fun fillRail(ids: List<Int>, rail: WindowRect, alongWidth: Boolean) {
            val extent = if (alongWidth) rail.width else rail.height
            ids.forEachIndexed { i, id ->
                val start = extent * i / ids.size
                val end = extent * (i + 1) / ids.size
                slots[id] = if (alongWidth) rail.copy(left = rail.left + start, right = rail.left + end)
                    else rail.copy(top = rail.top + start, bottom = rail.top + end)
            }
        }
        when (actualPreset) {
            MultitaskPreset.TOP -> fillRail(railIds, body.copy(bottom = main.top), true)
            MultitaskPreset.RIGHT -> fillRail(railIds, body.copy(left = main.right), false)
            MultitaskPreset.DUAL -> {
                val leftCount = (railIds.size + 1) / 2
                fillRail(railIds.take(leftCount), body.copy(right = main.left), false)
                fillRail(railIds.drop(leftCount), body.copy(left = main.right), false)
            }
            MultitaskPreset.GRID4, MultitaskPreset.GRID6, MultitaskPreset.GRID4_RIGHT, MultitaskPreset.GRID6_RIGHT -> {
                val rail = if (actualPreset.railOnRight) body.copy(left = main.right) else body.copy(right = main.left)
                val rows = (railIds.size + 1) / 2
                // Keep the pane filled even when there are fewer apps than the selected capacity.
                repeat(rows) { row ->
                    val rowArea = rail.copy(top = rail.top + rail.height * row / rows,
                        bottom = rail.top + rail.height * (row + 1) / rows)
                    fillRail(railIds.drop(row * 2).take(2), rowArea, true)
                }
            }
            else -> fillRail(railIds, body.copy(right = main.left), false)
        }
        return MultitaskLayout(bar, main, slots, order, page, pages, horizontal, actualPreset)
    }
    /** Two equal live panes with a user-selected preview stack on either edge. */
    private fun planTwin(bar: WindowRect, body: WindowRect, density: Float, order: List<Int>,
        requestedPage: Int, focused: Int?, preset: MultitaskPreset): MultitaskLayout {
        if (order.size <= 1) {
            val future = if (order.size == 1) body.copy(left = body.left + body.width / 2) else null
            return MultitaskLayout(bar, body, order.firstOrNull()?.let { mapOf(it to body) }.orEmpty(),
                order, 0, 1, false, preset, future, focused)
        }
        val capacity = (body.height / (94f * density).roundToInt().coerceAtLeast(1)).coerceIn(1, 4)
        val breadth = (body.width * .22f).roundToInt().coerceIn(1, body.width - 2)
        val existingRail = order.size > 2
        val rail = if (preset.railOnRight) body.copy(left = body.right - breadth) else body.copy(right = body.left + breadth)
        val mainLeft = if (existingRail && !preset.railOnRight) rail.right else body.left
        val mainRight = if (existingRail && preset.railOnRight) rail.left else body.right
        val middle = mainLeft + (mainRight - mainLeft) / 2
        val left = body.copy(left = mainLeft, right = middle)
        val right = body.copy(left = middle, right = mainRight)
        val slots = linkedMapOf(order[0] to left, order[1] to right)
        val pages = if (existingRail) (order.size - 3) / capacity + 1 else 1
        val page = requestedPage.coerceIn(0, pages - 1)
        val railIds = order.drop(2 + page * capacity).take(capacity)
        railIds.forEachIndexed { idx, id ->
            slots[id] = rail.copy(top = body.top + body.height * idx / railIds.size,
                bottom = body.top + body.height * (idx + 1) / railIds.size)
        }
        // Canonical left pane buffer for all apps; odd pixel width on right does not trigger resize.
        return MultitaskLayout(bar, left, slots, order, page, pages, false, preset,
            if (existingRail) null else rail, focused)
    }

}
