package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.lengsukq.opaldesk.prefs.SavedCanvasCrop
import io.github.lengsukq.opaldesk.ui.OpalPalette

/** Live crop selection. A pinch affects the source texture in its own tile, never the camera. */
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
    onPreviewPoseChanged: (CanvasCropPreviewPose) -> Unit = {},
    leftInsetDp: Float = 0f,
    rightInsetDp: Float = 0f,
) {
    var draft by remember(tile.key, initial) { mutableStateOf(CanvasCropDraft(initial)) }
    var selectedRatio by remember(tile.key) { mutableStateOf(0f) }
    var snap by remember(tile.key) { mutableStateOf(true) }
    val publishPose by rememberUpdatedState(onPreviewPoseChanged)
    val latestTile by rememberUpdatedState(tile)
    val accent = OpalPalette.AccentCyan

    Box(modifier.fillMaxSize().zIndex(40f)) {
        Canvas(
            Modifier.fillMaxSize()
                .semantics { contentDescription = windowTitle }
                .pointerInput(state, tile.key, initial, viewport, sourceAspect) {
                    editCanvasCrop(
                        content = { CanvasGeometry.screenRect(latestTile, state.camera, viewport) },
                        read = { draft },
                        publish = { next ->
                            if (next.pose != draft.pose) publishPose(next.pose)
                            draft = next
                        },
                        getRatio = { if (selectedRatio > 0f) selectedRatio / sourceAspect else 0f },
                        shouldSnap = { snap },
                        grabCamera = state::grabCamera,
                    )
                },
        ) {
            val image = CanvasGeometry.screenRect(latestTile, state.camera, viewport)
            val frame = draft.frame
            val box = Rect(image.left + frame.left * image.width, image.top + frame.top * image.height,
                image.left + frame.right * image.width, image.top + frame.bottom * image.height)
            if (box.width > 0f && box.height > 0f) drawCropFrame(box, accent)
        }
        CanvasCropControls(
            topInsetDp, bottomInsetDp, leftInsetDp, rightInsetDp, selectedRatio, snap,
            onRatio = { ratio ->
                selectedRatio = ratio
                if (ratio > 0f) draft = draft.withSelection(CanvasCropGeometry.fit(draft.selection, ratio / sourceAspect))
            },
            onSnap = { snap = !snap },
            onCancel = onCancel,
            onDone = { onApply(draft.selection) },
        )
    }
}

private fun DrawScope.drawCropFrame(box: Rect, accent: Color) {
    val visible = box.intersect(Rect(Offset.Zero, size))
    val shade = Color.Black.copy(alpha = .58f)
    if (visible.isEmpty) {
        drawRect(shade)
        return
    }
    drawRect(shade, Offset.Zero, Size(size.width, visible.top))
    drawRect(shade, Offset(0f, visible.bottom), Size(size.width, size.height - visible.bottom))
    drawRect(shade, Offset(0f, visible.top), Size(visible.left, visible.height))
    drawRect(shade, visible.topRight, Size(size.width - visible.right, visible.height))
    drawRect(color = Color.White.copy(alpha = .85f), topLeft = box.topLeft, size = box.size,
        style = Stroke(1.dp.toPx()))
    val leg = minOf(14.dp.toPx(), box.width * .22f, box.height * .22f)
    val thickness = 2.5.dp.toPx()
    fun corner(point: Offset, xSign: Int, ySign: Int) {
        drawLine(accent, point, point + Offset(leg * xSign, 0f), thickness, StrokeCap.Round)
        drawLine(accent, point, point + Offset(0f, leg * ySign), thickness, StrokeCap.Round)
    }
    corner(box.topLeft, 1, 1)
    corner(box.topRight, -1, 1)
    corner(box.bottomLeft, 1, -1)
    corner(box.bottomRight, -1, -1)
}
