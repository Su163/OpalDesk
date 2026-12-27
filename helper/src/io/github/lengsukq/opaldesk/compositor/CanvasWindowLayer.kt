package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import io.github.lengsukq.opaldesk.protocol.WindowRect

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
 * Normalize the visible source box before applying the display-only crop or editor preview.
 * A pinned render resolution may have a centered letterbox in the committed layout. The
 * world tile represents the source aspect (not those margins). Compose maps pointers back
 * through this same layer and the existing live view remains mounted.
 */
internal fun Modifier.canvasWindowContent(view: CanvasWindowView, sourceBounds: Rect): Modifier =
    graphicsLayer {
        // Clip the selected source before fitting. An aspect mismatch must produce inert margins,
        // never stretched app pixels or previously cropped content visible in the margins.
        val tile = view.session.renderingTile(view.key)
        val crop = view.session.renderingCrop(view.key)
        val aspect = crop?.aspectRatio(view.sourceAspect) ?: view.sourceAspect
        val fitted = CanvasCropSourceBounds.destination(tile?.width ?: 1f, tile?.height ?: 1f, aspect,
            tile?.freeSize == true, crop != null, sourceBounds)
        transformOrigin = TransformOrigin(0f, 0f)
        scaleX = fitted.width
        scaleY = fitted.height
        translationX = fitted.left * size.width
        translationY = fitted.top * size.height
        clip = true
    }.graphicsLayer {
        val sx = sourceBounds.width.coerceAtLeast(.0001f)
        val sy = sourceBounds.height.coerceAtLeast(.0001f)
        val edit = view.session.cropEdit?.takeIf { it.key == view.key }
        val crop = view.session.renderingCrop(view.key)?.takeIf { it.valid }
        val zoomX: Float
        val zoomY: Float
        val offsetX: Float
        val offsetY: Float
        if (edit != null) {
            val preview = view.session.cropPreviewPose
            zoomX = preview.scale
            zoomY = preview.scale
            offsetX = preview.offsetX
            offsetY = preview.offsetY
        } else {
            zoomX = 1f / ((crop?.right ?: 1f) - (crop?.left ?: 0f)).coerceAtLeast(.0001f)
            zoomY = 1f / ((crop?.bottom ?: 1f) - (crop?.top ?: 0f)).coerceAtLeast(.0001f)
            offsetX = -(crop?.left ?: 0f) * zoomX
            offsetY = -(crop?.top ?: 0f) * zoomY
        }
        transformOrigin = TransformOrigin(0f, 0f)
        scaleX = zoomX / sx
        scaleY = zoomY / sy
        translationX = (offsetX - sourceBounds.left * scaleX) * size.width
        translationY = (offsetY - sourceBounds.top * scaleY) * size.height
    }

/**
 * Draw-only projection: the window keeps its committed frame as its Compose layout, while
 * this layer maps its world center and scales around its center. Camera moves and drag previews
 * never request a frame; the independent native-frame host acts only on committed window sizes.
 */
internal fun Modifier.canvasWindowLayer(view: CanvasWindowView, frame: WindowRect): Modifier = graphicsLayer {
    val camera = view.session.camera
    val tile = view.session.renderingTile(view.key)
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
        translationX = center.x - (frame.left + frame.width * .5f)
        translationY = center.y - (frame.top + frame.height * .5f)
    }
}
