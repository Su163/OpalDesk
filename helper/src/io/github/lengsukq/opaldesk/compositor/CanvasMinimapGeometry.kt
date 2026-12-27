package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.min

/** Map pixels and board units have separate origins. Never apply an origin twice. */
internal class CanvasMinimapProjection private constructor(
    private val worldOrigin: Offset,
    private val mapOrigin: Offset,
    private val scale: Float,
) {
    fun toMap(world: Offset): Offset = mapOrigin + (world - worldOrigin) * scale
    fun toWorld(point: Offset): Offset = worldOrigin + (point - mapOrigin) / scale

    companion object {
        fun fit(view: Rect, tiles: Rect?, size: Size, inset: Float): CanvasMinimapProjection? {
            val width = size.width - 2f * inset
            val height = size.height - 2f * inset
            if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return null
            val board = tiles?.let { union(view, it) } ?: view
            val scale = min(width / board.width, height / board.height)
            if (!scale.isFinite() || scale <= 0f) return null
            val origin = Offset((size.width - board.width * scale) * .5f, (size.height - board.height * scale) * .5f)
            return CanvasMinimapProjection(board.topLeft, origin, scale)
        }

        fun visibleWorld(camera: CanvasCamera, viewport: CanvasViewport): Rect {
            val scale = viewport.basePx * camera.zoom
            val halfWidth = viewport.width * .5f / scale
            val halfHeight = viewport.height * .5f / scale
            return Rect(camera.centerX - halfWidth, camera.centerY - halfHeight,
                camera.centerX + halfWidth, camera.centerY + halfHeight)
        }

        fun tileBounds(tiles: List<CanvasTile>): Rect? {
            var bounds: Rect? = null
            for (tile in tiles) {
                if (!tile.valid) continue
                val next = tile.worldRect()
                bounds = bounds?.let { union(it, next) } ?: next
            }
            return bounds
        }

        private fun union(a: Rect, b: Rect) = Rect(
            minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom),
        )
    }
}

/** The exact projection and finger-to-camera offset at DOWN remain fixed until release. */
internal class CanvasMapGrab(
    val projection: CanvasMinimapProjection,
    down: Offset,
    private val startCamera: CanvasCamera,
) {
    private val grabbed = projection.toWorld(down)

    fun cameraAt(pointer: Offset): CanvasCamera {
        val delta = projection.toWorld(pointer) - grabbed
        return startCamera.copy(centerX = startCamera.centerX + delta.x, centerY = startCamera.centerY + delta.y)
    }
}
