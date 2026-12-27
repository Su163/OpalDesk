package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.SavedCanvasCrop
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.desktopMotionClick
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource

/** Live crop selection over the still-running window. No bitmap copy or daemon resize. */
@Composable
internal fun CanvasCropEditor(
    windowTitle: String,
    sourceAspect: Float,
    tile: CanvasTile,
    state: CanvasSessionState,
    viewport: CanvasViewport,
    initial: SavedCanvasCrop,
    topInsetDp: Float,
    bottomInsetDp: Float,
    onCancel: () -> Unit,
    onApply: (SavedCanvasCrop) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var draft by remember(windowTitle, initial) { mutableStateOf(initial) }
    var selectedRatio by remember { mutableStateOf(0f) }
    var snap by remember { mutableStateOf(true) }
    val rect = CanvasGeometry.screenRect(tile, state.camera, viewport)
    val latestRect by rememberUpdatedState(rect)
    val latestDraft by rememberUpdatedState(draft)
    val latestViewport by rememberUpdatedState(viewport)
    val slopX = with(density) { 16.dp.toPx() }
    val slopY = with(density) { 16.dp.toPx() }

    Box(modifier.fillMaxSize().zIndex(40f)) {
        Canvas(Modifier.fillMaxSize().pointerInput(windowTitle, state, tile, latestViewport) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val r = latestRect
                if (r.width <= 0f || r.height <= 0f) return@awaitEachGesture
                val startX = (down.position.x - r.left) / r.width
                val startY = (down.position.y - r.top) / r.height
                val handle = CanvasCropGeometry.hit(latestDraft, startX, startY,
                    slopX / r.width, slopY / r.height)
                val before = latestDraft
                val dragAspect = if (selectedRatio > 0f) selectedRatio / sourceAspect else 0f
                var pinching = false
                var lastSpan = 0f
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    if (pressed.size >= 2) {
                        pinching = true
                        val span = (pressed[0].position - pressed[1].position).getDistance()
                        if (lastSpan > 0f && span > 0f) {
                            draft = CanvasCropGeometry.pinch(draft, span / lastSpan)
                        }
                        lastSpan = span
                        pressed.forEach { it.consume() }
                        continue
                    }
                    if (pinching) {
                        pressed.forEach { it.consume() }
                        continue
                    }
                    val change = pressed.first()
                    if (change.pressed) {
                        val rNow = latestRect
                        val x = ((change.position.x - rNow.left) / rNow.width).coerceIn(0f, 1f)
                        val y = ((change.position.y - rNow.top) / rNow.height).coerceIn(0f, 1f)
                        val dragged = CanvasCropGeometry.drag(before, handle, startX, startY, x, y, dragAspect)
                        val snapped = if (snap) CanvasCropGeometry.snap(dragged, .025f) else dragged
                        draft = if (dragAspect > 0f) CanvasCropGeometry.fit(snapped, dragAspect) else snapped
                        change.consume()
                    } else break
                }
            }
        }) {
            val selected = Rect(
                rect.left + draft.left * rect.width,
                rect.top + draft.top * rect.height,
                rect.left + draft.right * rect.width,
                rect.top + draft.bottom * rect.height,
            )
            val shade = Color(0x99000000)
            drawRect(shade, Offset.Zero, Size(size.width, selected.top.coerceAtLeast(0f)))
            drawRect(shade, Offset(0f, selected.bottom), Size(size.width, (size.height - selected.bottom).coerceAtLeast(0f)))
            drawRect(shade, Offset(0f, selected.top.coerceAtLeast(0f)),
                Size(selected.left.coerceAtLeast(0f), selected.height.coerceAtLeast(0f)))
            drawRect(shade, Offset(selected.right, selected.top),
                Size((size.width - selected.right).coerceAtLeast(0f), selected.height.coerceAtLeast(0f)))
            drawRect(Color(0xFF6FE9CD), selected.topLeft, selected.size, style = Stroke(with(density) { 2.dp.toPx() }))
            val handle = with(density) { 10.dp.toPx() }
            listOf(selected.topLeft, selected.topRight, selected.bottomLeft, selected.bottomRight).forEach { point ->
                drawRect(Color(0xFF6FE9CD), point - Offset(handle, handle),
                    Size(handle * 2f, handle * 2f))
            }
        }

        Row(Modifier.fillMaxWidth().padding(top = (topInsetDp + 10f).dp, start = 14.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CropTextButton(stringResource(R.string.canvas_crop_cancel), Color(0xFFEDF4F8), onCancel)
            OpalText(stringResource(R.string.canvas_crop_title), Modifier.weight(1f),
                fontSize = 16.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
            CropTextButton(stringResource(R.string.canvas_crop_done), Color(0xFF6FE9CD)) { onApply(draft) }
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .background(Color(0xE6111419), RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
            .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = (bottomInsetDp + 10f).dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OpalText(stringResource(R.string.canvas_crop_hint), fontSize = 12.sp, color = Color(0xFFB8C2CC))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CanvasCropRatio(stringResource(R.string.canvas_crop_free), selectedRatio == 0f) {
                    selectedRatio = 0f
                }
                CanvasCropRatio("16:9", selectedRatio == 16f / 9f) {
                    selectedRatio = 16f / 9f
                    draft = CanvasCropGeometry.fit(draft, selectedRatio / sourceAspect)
                }
                CanvasCropRatio("4:3", selectedRatio == 4f / 3f) {
                    selectedRatio = 4f / 3f
                    draft = CanvasCropGeometry.fit(draft, selectedRatio / sourceAspect)
                }
                CanvasCropRatio("1:1", selectedRatio == 1f) {
                    selectedRatio = 1f
                    draft = CanvasCropGeometry.fit(draft, 1f / sourceAspect)
                }
            }
            Row(Modifier.fillMaxWidth()) {
                CanvasCropRatio(
                    if (snap) stringResource(R.string.canvas_crop_snap_on)
                    else stringResource(R.string.canvas_crop_snap_off),
                    snap,
                ) { snap = !snap }
            }
        }
    }
}

@Composable
private fun CropTextButton(label: String, color: Color, onClick: () -> Unit) {
    Box(Modifier.desktopMotionClick(onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp)) {
        OpalText(label, fontSize = 14.sp, color = color, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.CanvasCropRatio(
    label: String, selected: Boolean, onClick: () -> Unit,
) {
    Box(Modifier.weight(1f).background(
        if (selected) Color(0x266FE9CD) else Color(0xFF1D252F),
        RoundedCornerShape(8.dp),
    ).desktopMotionClick(onClick = onClick).padding(vertical = 9.dp),
        contentAlignment = Alignment.Center) {
        OpalText(label, fontSize = 13.sp, color = if (selected) Color(0xFF6FE9CD) else Color(0xFFEDF4F8))
    }
}
