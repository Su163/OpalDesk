package io.github.lengsukq.opaldesk.compositor

import android.view.KeyEvent
import android.view.PointerIcon as AndroidPointerIcon
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.*
import kotlin.math.roundToInt

/** Only a short grip owns input. The rest of the boundary remains application content. */
@Composable
internal fun BoxScope.TwinPaneDividerHandle(ui: WorkspaceUiState, layout: MultitaskLayout,
    windows: Map<Int, CompositorWindow>) {
    val divider = layout.twinDivider ?: return
    val ctx = LocalContext.current
    val profile by ProfileConfigStore.stateFlow.collectAsState()
    val input = MultitaskSplitInput(ui, layout, ctx, profile.activeSlotId, profile.loadRevision,
        profile.workingConfig.multitaskLayouts, LocalDesktopRenderGrant.current,
        MultitaskSplitMembers.capture(layout, windows))
    val axis = divider.axis
    val drag = ui.multitask.splitDrag?.takeIf { it.layout == layout }
    val description = packStringResource(R.string.multitask_twin_split_adjust)
    val reset = packStringResource(R.string.multitask_split_reset)
    val focus = remember { FocusRequester() }
    val cursor = remember(ctx) { PointerIcon(AndroidPointerIcon.getSystemIcon(ctx, AndroidPointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW)) }
    val ratio = drag?.let { axis.ratio(it.height) } ?: axis.ratio(axis.height)
    if (drag != null) {
        val color = OpalPalette.AccentBlue
        Canvas(Modifier.matchParentSize()) {
            val x = (divider.area.left + drag.height).toFloat()
            drawLine(color, Offset(x, divider.area.top.toFloat()), Offset(x, divider.area.bottom.toFloat()), 2.dp.toPx())
        }
    }
    val (w, h) = with(LocalDensity.current) { 36.dp.roundToPx() to 52.dp.roundToPx() }
    Box(Modifier.offset { IntOffset(divider.boundary - w / 2, divider.area.top + (divider.area.height - h) / 2) }
        .size(36.dp, 52.dp).pointerHoverIcon(cursor).focusRequester(focus)
        .onPreviewKeyEvent { event ->
            val key = event.nativeKeyEvent
            if (!key.hasNoModifiers() || key.keyCode !in listOf(KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0)) return@onPreviewKeyEvent false
            if (key.action == KeyEvent.ACTION_UP && !key.isCanceled) {
                when (key.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> input.commit(axis.ratio(axis.height - (axis.extent * .05f).roundToInt()))
                    KeyEvent.KEYCODE_DPAD_RIGHT -> input.commit(axis.ratio(axis.height + (axis.extent * .05f).roundToInt()))
                    else -> input.commit(0)
                }
            }
            true
        }.focusable().semantics {
            contentDescription = description
            stateDescription = "${ratio / 10}% / ${100 - ratio / 10}%"
            progressBarRangeInfo = ProgressBarRangeInfo((ratio / 10f),
                (axis.ratio(axis.minimum) / 10f)..(axis.ratio(axis.maximum) / 10f))
            setProgress { value -> value.isFinite() && input.commit(axis.ratio((value.coerceIn(0f, 100f) * axis.extent / 100f).roundToInt())) }
            customActions = listOf(CustomAccessibilityAction(reset) { input.commit(0) })
        }.pointerInput(input) {
            detectTapGestures(onTap = { focus.requestFocus() }, onDoubleTap = { input.commit(0) })
        }.pointerInput(input) { trackMultitaskDivider(input) }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(14.dp, 46.dp).clip(OpalShapes.capsule).background(OpalPalette.WindowCanvasBg),
            contentAlignment = Alignment.Center) {
            Box(Modifier.size(4.dp, 30.dp).background(OpalPalette.AccentBlue, OpalShapes.capsule))
        }
    }
}
