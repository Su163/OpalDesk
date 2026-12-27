package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.lengsukq.opaldesk.protocol.WindowRect
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * A view over an unbounded board. All persisted coordinates use world units: at zoom 1,
 * 1000 units span the shorter side of the usable viewport. Pixel sizes stay out of the model.
 */
internal data class CanvasCamera(val centerX: Float, val centerY: Float, val zoom: Float) {
    val valid: Boolean
        get() = centerX.isFinite() && centerY.isFinite() && zoom.isFinite() && zoom > 0f

    companion object {
        /** At zoom 1 a screen point maps to the same screen point it occupied before entering Canvas. */
        fun identity(viewport: CanvasViewport): CanvasCamera = CanvasCamera(
            viewport.width * .5f / viewport.basePx,
            viewport.height * .5f / viewport.basePx,
            1f,
        )
    }
}

internal enum class CanvasAttention { READING, OVERVIEW }

/** A live window's place on the board. Identity is the stable window key, never a windowId. */
internal data class CanvasTile(
    val key: String,
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float,
) {
    val valid: Boolean
        get() = key.isNotEmpty() && centerX.isFinite() && centerY.isFinite() &&
            width.isFinite() && height.isFinite() && width > 0f && height > 0f

    val left: Float get() = centerX - width * .5f
    val top: Float get() = centerY - height * .5f
    val right: Float get() = centerX + width * .5f
    val bottom: Float get() = centerY + height * .5f

    fun worldRect(): Rect = Rect(left, top, right, bottom)

    fun overlaps(other: CanvasTile, gap: Float = 0f): Boolean =
        left < other.right + gap && right + gap > other.left &&
            top < other.bottom + gap && bottom + gap > other.top

    fun movedBy(worldDx: Float, worldDy: Float): CanvasTile =
        copy(centerX = centerX + worldDx, centerY = centerY + worldDy)
}

internal data class CanvasViewport(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = (right - left).coerceAtLeast(1f)
    val height: Float get() = (bottom - top).coerceAtLeast(1f)
    val basePx: Float get() = min(width, height) / CanvasGeometry.WORLD_SPAN
    val center: Offset get() = Offset(left + width * .5f, top + height * .5f)

    companion object {
        fun of(canvasWidth: Int, canvasHeight: Int, left: Float = 0f, top: Float = 0f,
            right: Float = canvasWidth.toFloat(), bottom: Float = canvasHeight.toFloat()): CanvasViewport {
            val safeRight = max(left + 1f, right.coerceIn(1f, canvasWidth.toFloat().coerceAtLeast(1f)))
            val safeBottom = max(top + 1f, bottom.coerceIn(1f, canvasHeight.toFloat().coerceAtLeast(1f)))
            return CanvasViewport(max(0f, left), max(0f, top), safeRight, safeBottom)
        }
    }
}

internal object CanvasGeometry {
    const val WORLD_SPAN = 1000f
    const val MIN_ZOOM = .02f
    const val MAX_ZOOM = 5f
    const val OVERVIEW_ENTER_ZOOM = .45f
    const val OVERVIEW_EXIT_ZOOM = .60f
    const val TILE_GAP = 48f
    const val FIT_PADDING_PX = 18f

    fun screenToWorld(screen: Offset, camera: CanvasCamera, viewport: CanvasViewport): Offset {
        val scale = viewport.basePx * camera.zoom
        return Offset(
            camera.centerX + (screen.x - viewport.center.x) / scale,
            camera.centerY + (screen.y - viewport.center.y) / scale,
        )
    }

    fun worldToScreen(world: Offset, camera: CanvasCamera, viewport: CanvasViewport): Offset {
        val scale = viewport.basePx * camera.zoom
        return Offset(
            viewport.center.x + (world.x - camera.centerX) * scale,
            viewport.center.y + (world.y - camera.centerY) * scale,
        )
    }

    fun screenRect(tile: CanvasTile, camera: CanvasCamera, viewport: CanvasViewport): Rect {
        val scale = viewport.basePx * camera.zoom
        val center = worldToScreen(Offset(tile.centerX, tile.centerY), camera, viewport)
        return Rect(center.x - tile.width * scale * .5f, center.y - tile.height * scale * .5f,
            center.x + tile.width * scale * .5f, center.y + tile.height * scale * .5f)
    }

    /** Zoom while keeping the world point under [screen] fixed. */
    fun zoomAt(screen: Offset, targetZoom: Float, camera: CanvasCamera, viewport: CanvasViewport): CanvasCamera {
        if (!targetZoom.isFinite()) return camera
        val zoom = targetZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val world = screenToWorld(screen, camera, viewport)
        val scale = viewport.basePx * zoom
        return CanvasCamera(
            world.x - (screen.x - viewport.center.x) / scale,
            world.y - (screen.y - viewport.center.y) / scale,
            zoom,
        )
    }

    fun panBy(camera: CanvasCamera, screenDx: Float, screenDy: Float, viewport: CanvasViewport): CanvasCamera {
        val scale = viewport.basePx * camera.zoom
        return camera.copy(centerX = camera.centerX - screenDx / scale, centerY = camera.centerY - screenDy / scale)
    }

    /** Frame every valid tile. No forced magnification; a lone small window is still shown whole. */
    fun fit(tiles: List<CanvasTile>, viewport: CanvasViewport, paddingPx: Float = FIT_PADDING_PX): CanvasCamera? {
        val valid = tiles.filter { it.valid }
        if (valid.isEmpty()) return null
        val left = valid.minOf { it.left }
        val top = valid.minOf { it.top }
        val right = valid.maxOf { it.right }
        val bottom = valid.maxOf { it.bottom }
        val pad = paddingPx.coerceIn(0f, min(viewport.width, viewport.height) * .35f)
        val availableWidth = (viewport.width - pad * 2f).coerceAtLeast(1f)
        val availableHeight = (viewport.height - pad * 2f).coerceAtLeast(1f)
        val worldWidth = (right - left).coerceAtLeast(1f)
        val worldHeight = (bottom - top).coerceAtLeast(1f)
        val zoom = min(
            availableWidth / (worldWidth * viewport.basePx),
            availableHeight / (worldHeight * viewport.basePx),
        ).coerceIn(MIN_ZOOM, 1f)
        return CanvasCamera((left + right) * .5f, (top + bottom) * .5f, zoom)
    }

    /** Center one window with the same padding fit uses; never magnify a window smaller than native. */
    fun alignedTo(tile: CanvasTile, viewport: CanvasViewport, paddingPx: Float = FIT_PADDING_PX): CanvasCamera? {
        if (!tile.valid) return null
        val pad = paddingPx.coerceIn(0f, min(viewport.width, viewport.height) * .35f)
        val availableWidth = (viewport.width - pad * 2f).coerceAtLeast(1f)
        val availableHeight = (viewport.height - pad * 2f).coerceAtLeast(1f)
        val zoom = min(
            availableWidth / (tile.width * viewport.basePx),
            availableHeight / (tile.height * viewport.basePx),
        ).coerceIn(MIN_ZOOM, 1f)
        return CanvasCamera(tile.centerX, tile.centerY, zoom)
    }

    /** Put [preferred] in the first non-overlapping column row near the requested anchor. */
    fun placeWithoutOverlap(preferred: CanvasTile, others: List<CanvasTile>, gap: Float = TILE_GAP): CanvasTile {
        val collisionGap = gap.coerceAtLeast(0f)
        val width = preferred.width.coerceAtLeast(1f)
        val height = preferred.height.coerceAtLeast(1f)
        val stepX = width + collisionGap
        val stepY = height + collisionGap
        for (column in 0 until 8) {
            for (row in 0 until 8) {
                val candidate = preferred.copy(
                    centerX = preferred.centerX + stepX * column,
                    centerY = preferred.centerY + stepY * row,
                )
                if (others.none { it.overlaps(candidate, collisionGap) }) return candidate
            }
        }
        val right = others.maxOfOrNull { it.right } ?: preferred.left
        return preferred.copy(centerX = right + collisionGap + width * .5f)
    }

    /** Hysteresis: zooming in/out around one threshold must not make attention flap. */
    fun attentionAfterZoom(current: CanvasAttention, zoom: Float): CanvasAttention {
        if (!zoom.isFinite()) return current
        return when (current) {
            CanvasAttention.READING -> if (zoom <= OVERVIEW_ENTER_ZOOM) CanvasAttention.OVERVIEW else current
            CanvasAttention.OVERVIEW -> if (zoom >= OVERVIEW_EXIT_ZOOM) CanvasAttention.READING else current
        }
    }
}

/** Committed scene frames are the single live authority for tile geometry. */
internal fun CanvasViewport.tileFromFrame(key: String, frame: WindowRect): CanvasTile = CanvasTile(
    key = key,
    centerX = (frame.left + frame.width * .5f - left) / basePx,
    centerY = (frame.top + frame.height * .5f - top) / basePx,
    width = frame.width.coerceAtLeast(1) / basePx,
    height = frame.height.coerceAtLeast(1) / basePx,
)

/** A logarithmic zoom spring must be closed over its own axis; this keeps log to one place. */
internal fun CanvasCamera.zoomLog(): Float = ln(zoom.coerceAtLeast(CanvasGeometry.MIN_ZOOM))
internal fun canvasZoomFromLog(logZoom: Float): Float = exp(logZoom).coerceIn(CanvasGeometry.MIN_ZOOM, CanvasGeometry.MAX_ZOOM)

/** Linear interpolation used by chrome that must never change measured window geometry. */
internal fun lerpCanvas(a: Float, b: Float, t: Float): Float = a + (b - a) * t
