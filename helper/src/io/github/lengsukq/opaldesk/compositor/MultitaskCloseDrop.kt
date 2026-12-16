package io.github.lengsukq.opaldesk.compositor

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.MultitaskRailEdge
import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import io.github.lengsukq.opaldesk.ui.OpalGlyphIcon
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalShapes
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.desktopMenuGlass
import kotlin.math.roundToInt

internal data class MultitaskCloseWindow(
    val id: Int, val appKey: String, private val task: Int, private val display: Int, private val uniqueDisplay: String,
) {
    fun currentIn(scene: CompositorScene): Boolean =
        scene.windows.any { it.windowId == id && forWindow(it) == this }

    companion object {
        fun forWindow(window: CompositorWindow): MultitaskCloseWindow? {
            // CLOSE removes the Android task on its owned display. Do not offer it
            // for an unverified, relaunched, hibernated or already migrated task.
            if (!window.taskVerified || window.taskId <= 0 || window.displayId <= 0 ||
                window.isHibernated || window.stageParked || window.isFullscreen) return null
            return MultitaskCloseWindow(window.windowId, window.appKey, window.taskId, window.displayId, window.displayUniqueId)
        }
    }
}

/** One stationary capsule is both the visible target and the exact destructive hit area. */
internal data class MultitaskCloseDrop(
    val window: MultitaskCloseWindow, val bounds: WindowRect,
    val modeGeneration: Long, val slotId: Int, val slotRevision: Long,
) {
    fun isCurrent(generation: Long, profile: ProfileStoreState, scene: CompositorScene): Boolean =
        generation == modeGeneration && profile.activeSlotId == slotId && profile.loadRevision == slotRevision &&
            window.currentIn(scene)

    fun contains(point: Offset): Boolean {
        if (!point.x.isFinite() || !point.y.isFinite() ||
            point.x < bounds.left || point.x >= bounds.right || point.y < bounds.top || point.y >= bounds.bottom) return false
        val radius = bounds.height / 2f
        val dx = point.x - point.x.coerceIn(bounds.left + radius, bounds.right - radius)
        val dy = point.y - (bounds.top + radius)
        return dx * dx + dy * dy <= radius * radius
    }

    companion object {
        private const val WIDTH_DP = 184f
        private const val HEIGHT_DP = 48f
        private const val MIN_WIDTH_DP = 88f
        private const val INSET_DP = 16f
        private const val COMPACT_INSET_DP = 8f

        fun zone(layout: MultitaskLayout, density: Float): WindowRect? {
            if (density <= 0f || !density.isFinite()) return null
            fun px(value: Float) = (value * density).roundToInt()
            val bottomRail = if (layout.railEdge == MultitaskRailEdge.BOTTOM)
                layout.slots.entries.filterNot { layout.isMain(it.key) }.minOfOrNull { it.value.top } else null
            // Stay above a bottom preview rail. On very shallow layouts, preserve at
            // least a touch target rather than scaling down the icon or stealing a row.
            val bottom = bottomRail ?: layout.canvasBottom
            val available = bottom - layout.toolbar.bottom
            val height = px(HEIGHT_DP).coerceAtLeast(1)
            val inset = px(if (available >= px(HEIGHT_DP + 2 * INSET_DP)) INSET_DP else COMPACT_INSET_DP)
            val width = minOf(px(WIDTH_DP), layout.toolbar.width - 2 * inset)
            if (available < height + 2 * inset || width < maxOf(height, px(MIN_WIDTH_DP))) return null
            val left = (layout.toolbar.width - width) / 2
            return WindowRect(left, bottom - inset - height, left + width, bottom - inset)
        }
    }
}

@Composable
internal fun MultitaskCloseTarget(drop: MultitaskCloseDrop, armed: Boolean) {
    val label = stringResource(if (armed) R.string.multitask_close_release else R.string.multitask_close_drop)
    val danger = OpalPalette.AccentDanger
    val shape = OpalShapes.capsule
    val emphasis = animateFloatAsState(if (armed) 1f else 0f,
        DesktopMotionStyle.FOCUS.spec(LocalDesktopChromeAppearance.current), label = "multitaskCloseTarget")
    Row(Modifier.multitaskSlot(drop.bounds).shadow(10.dp, shape)
        .desktopMenuGlass(shape, elevation = 0.dp, overWindow = true)
        .drawBehind {
            val t = emphasis.value
            val radius = CornerRadius(size.height / 2f)
            val rim = (1 + t * .5f).dp.toPx()
            drawRoundRect(danger.copy(alpha = .06f + .15f * t), cornerRadius = radius)
            drawRoundRect(danger.copy(alpha = .45f + .55f * t), Offset(rim / 2, rim / 2),
                Size((size.width - rim).coerceAtLeast(0f), (size.height - rim).coerceAtLeast(0f)),
                CornerRadius((radius.x - rim / 2).coerceAtLeast(0f)), style = Stroke(rim))
        }.clearAndSetSemantics { contentDescription = label }
        .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        OpalGlyphIcon(ChromeGlyph.TRASH, tint = danger, size = 20.dp)
        OpalText(label, color = OpalPalette.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1)
    }
}
