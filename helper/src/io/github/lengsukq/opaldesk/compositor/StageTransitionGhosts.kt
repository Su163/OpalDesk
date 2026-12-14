package io.github.lengsukq.opaldesk.compositor

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.ui.DesktopMotion
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal data class StageWindowGhost(val id: Int, val frame: WindowRect, val bitmap: Bitmap, val thumbnail: Rect?, val incoming: Boolean)

/** One-shot cached previews provide a smooth outgoing transition without animating a live Surface. */
@Composable
internal fun StageTransitionGhostLayer(ui: WorkspaceUiState, towardRight: Boolean, canvasWidth: Int, canvasHeight: Int, modifier: Modifier = Modifier) {
    val ghosts = ui.stage.ghosts
    if (ghosts.isEmpty()) return
    val density = LocalDensity.current
    val appearance = LocalDesktopChromeAppearance.current
    val topRail = StageWorkspaceLayout.usesTopRail(canvasWidth, canvasHeight)
    val progress = remember(ghosts) { Animatable(0f) }
    val handoffs = remember(ghosts) { ghosts.filter { it.incoming }.associate { it.id to Animatable(1f) } }
    LaunchedEffect(ghosts, appearance.speed) {
        try {
            if (!StageSwitchMotionPolicy.enabled(appearance.speed,
                    coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f)) return@LaunchedEffect
            progress.animateTo(1f, tween(appearance.duration(DesktopMotion.STAGE_SWITCH), easing = DesktopMotion.Ease))
            // A slow app should not cover other apps that already have a live frame.
            coroutineScope {
                for ((id, fade) in handoffs) launch {
                    withTimeoutOrNull(DesktopMotion.SURFACE_HANDOFF_TIMEOUT_MS) {
                        while (BridgeClient.statusFlow.value.connected) {
                            val win = BridgeClient.sceneFlow.value.windows.firstOrNull { it.windowId == id } ?: break
                            if (StageSwitchMotionPolicy.readyForHandoff(ui.stage.busy,
                                    !win.isMinimized && !win.stageParked, win.isLive,
                                    LiveWindowPreviewRegistry.hasRenderedSurface(id))) break
                            delay(DesktopMotion.SURFACE_POLL_MS)
                        }
                    }
                    if (BridgeClient.statusFlow.value.connected) {
                        fade.animateTo(0f, tween(appearance.duration(DesktopMotion.SURFACE_HANDOFF_FADE),
                            easing = DesktopMotion.Ease))
                    } else fade.snapTo(0f)
                }
            }
        } finally {
            if (ui.stage.ghosts === ghosts) ui.stage.ghosts = emptyList()
        }
    }
    Box(modifier.fillMaxSize()) {
        ghosts.forEach { ghost ->
            if (!ghost.bitmap.isRecycled) key(ghost.id) {
                Image(ghost.bitmap.asImageBitmap(), null,
                    modifier = Modifier.offset { IntOffset(ghost.frame.left, ghost.frame.top) }
                        .size(with(density) { ghost.frame.width.toDp() }, with(density) { ghost.frame.height.toDp() })
                        .graphicsLayer {
                            val t = if (ghost.incoming) 1f - progress.value else progress.value
                            val target = ghost.thumbnail
                            val targetX = target?.center?.x ?: if (topRail) ghost.frame.left + ghost.frame.width / 2f else if (towardRight) canvasWidth - 48.dp.toPx() else 48.dp.toPx()
                            val targetY = target?.center?.y ?: if (topRail) 48.dp.toPx() else ghost.frame.top + ghost.frame.height / 2f
                            val targetScale = minOf((target?.width ?: 72.dp.toPx()) / ghost.frame.width.coerceAtLeast(1),
                                (target?.height ?: 72.dp.toPx()) / ghost.frame.height.coerceAtLeast(1))
                            alpha = handoffs[ghost.id]?.value ?: (1f - progress.value)
                            scaleX = 1f + (targetScale.coerceIn(.03f, 1f) - 1f) * t
                            scaleY = scaleX
                            translationX = (targetX - ghost.frame.left - ghost.frame.width / 2f) * t
                            translationY = (targetY - ghost.frame.top - ghost.frame.height / 2f) * t
                        }.clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Fit)
            }
        }
    }
}
