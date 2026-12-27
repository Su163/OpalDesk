package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer

/**
 * Camera projection handed to a window node. The camera and tile map are read only inside
 * the graphics-layer lambda below, so a moving camera invalidates drawing, not composition.
 */
internal class CanvasWindowView(
    val session: CanvasSessionState,
    val key: String,
    val viewport: CanvasViewport,
    val sourceAspect: Float,
    val preview: Boolean,
)

/**
 * Draw-only projection: the window keeps its committed frame as its Compose layout, while
 * this layer maps its world center and scales around its center. No frame/Binder resize is
 * involved. Pointer coordinates flow through the same Compose graphics layer.
 */
internal fun Modifier.canvasWindowLayer(view: CanvasWindowView): Modifier = graphicsLayer {
    val camera = view.session.camera
    val tile = view.session.tiles[view.key]
        ?: CanvasGeometry.tileAt(0, view.sourceAspect, view.key)
    val sourceWidth = size.width.coerceAtLeast(1f)
    val sourceHeight = size.height.coerceAtLeast(1f)
    val scale = view.viewport.basePx * camera.zoom
    transformOrigin = TransformOrigin(.5f, .5f)
    scaleX = tile.width * scale / sourceWidth
    scaleY = tile.height * scale / sourceHeight
    if (camera.valid && tile.valid) {
        val center = CanvasGeometry.worldToScreen(
            Offset(tile.centerX, tile.centerY), camera, view.viewport,
        )
        translationX = center.x - (size.width * .5f)
        translationY = center.y - (size.height * .5f)
    }
}
