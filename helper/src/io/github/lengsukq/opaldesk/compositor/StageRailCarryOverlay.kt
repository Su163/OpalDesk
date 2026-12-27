package io.github.lengsukq.opaldesk.compositor

import android.graphics.Bitmap
import android.view.ViewTreeObserver
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import io.github.lengsukq.opaldesk.ui.OpalShapes
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.desktopMenuGlass

/** Cancel immediately on owner loss: a physical UP can arrive before Compose's next frame. */
@Composable
internal fun ObserveStageCarryOwner(carry: StageRailCarryState, lifecycle: Lifecycle,
    activeId: Int, revision: Long?, rail: StageRailPlan, width: Int, height: Int, blocked: Boolean) {
    val view = LocalView.current
    DisposableEffect(carry, blocked) {
        if (blocked) carry.invalidateGesture()
        onDispose { }
    }
    DisposableEffect(carry, lifecycle, view, activeId, revision, rail, width, height) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) carry.invalidate()
        }
        val tree = view.viewTreeObserver
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus -> if (!hasFocus) carry.invalidate() }
        lifecycle.addObserver(observer)
        tree.addOnWindowFocusChangeListener(focus)
        onDispose {
            lifecycle.removeObserver(observer)
            if (tree.isAlive) tree.removeOnWindowFocusChangeListener(focus)
            else if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(focus)
            carry.invalidate()
        }
    }
}

/** This is presentation only. The picked and returned cards use existing preview frames; no live
 * Surface is mounted here. Pointer/animation samples only translate the group's graphics layer. */
@Composable
internal fun StageRailCarryOverlay(state: StageRailCarryState, carry: StageRailCarry, rail: StageRailPlan,
    group: StageTaskGroup, name: String, members: List<CompositorWindow>, previews: Map<Int, Bitmap>,
    rootOrigin: Offset, lowMemory: Boolean, zh: Boolean, modifier: Modifier) {
    val chrome = LocalDesktopChromeAppearance.current
    val canAnimate = !lowMemory && chrome.speed > 0
    val restore = remember(carry) { Animatable(0f) }
    LaunchedEffect(carry, carry.returning, canAnimate) {
        if (carry.returning) {
            if (canAnimate) restore.animateTo(1f, DesktopMotionStyle.DOCK_SETTLE.spec(chrome))
            state.returned(carry)
        }
    }

    val grab = carry.grab
    val travel = with(LocalDensity.current) { rail.depthDp.coerceIn(60f, 108f).dp.toPx() }
    fun position() = lerp(carry.pointer, grab.down, restore.value)
    fun unfolded(point: Offset) = if (canAnimate) grab.unfolded(point, rail.edge, travel) else 1f
    Box(modifier.fillMaxSize().zIndex(2f)) {
        val card = Modifier.align(AbsoluteAlignment.TopLeft).clearAndSetSemantics {}.graphicsLayer {
            val point = position()
            val origin = grab.topLeft(point, unfolded(point)) - rootOrigin
            translationX = origin.x
            translationY = origin.y
        }
        StagePreviewTile(rail, group, name, members, previews, highlighted = false, dragging = false,
            lowMemory = lowMemory, modifier = card, previewModifier = Modifier, carryLift = {
                grab.initialLift + (1f - grab.initialLift) * unfolded(position())
            })
        val hint = when (carry.target) {
            StageRailDrop.Merge -> if (zh) "松手合并" else "Drop to merge"
            is StageRailDrop.Reorder -> if (zh) "松手调整顺序" else "Drop to reorder"
            null -> null
        }
        if (hint != null) {
            // The chip is not clipped to a 48 dp icon card or covered by the dragging finger.
            Box(Modifier.align(AbsoluteAlignment.TopLeft).clearAndSetSemantics {}.graphicsLayer {
                val p = position() - rootOrigin
                val gap = 22.dp.toPx()
                val left = rail.safe.left.toFloat()
                val top = rail.safe.top.toFloat()
                translationX = (p.x - size.width * .5f).coerceIn(left, (rail.safe.right - size.width).coerceAtLeast(left))
                val preferred = if (p.y - gap - size.height >= top) p.y - gap - size.height else p.y + gap
                translationY = preferred.coerceIn(top, (rail.safe.bottom - size.height).coerceAtLeast(top))
            }.desktopMenuGlass(OpalShapes.capsule, elevation = 6.dp, overWindow = true)
                .padding(horizontal = 8.dp, vertical = 4.dp)) { OpalText(hint, fontSize = 11.sp, maxLines = 1) }
        }
    }
}
