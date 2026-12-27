package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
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
        /** The reference camera used before a user or restored layout supplies another one. */
        fun origin(): CanvasCamera = CanvasCamera(0f, 0f, 1f)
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
    val freeSize: Boolean = false,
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
    const val MIN_ZOOM = .06f
    const val MAX_ZOOM = 5f
    const val OVERVIEW_ENTER_ZOOM = .46f
    const val OVERVIEW_EXIT_ZOOM = .54f
    const val FIT_WIDTH_FRACTION = .91f
    const val FIT_HEIGHT_FRACTION = .83f
    const val FIT_MAX_ZOOM = .44f
    const val FIT_PADDING_PX = 18f
    const val GRID_STEP = 940f
    const val GRID_COLUMNS = 3
    const val DEFAULT_TILE_EDGE = 785f
    const val MIN_TILE_EDGE = 240f
    const val MAX_TILE_EDGE = 1450f
    const val ACTIVE_MARGIN_FRACTION = .13f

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
    fun zoomAt(screen: Offset, targetZoom: Float, camera: CanvasCamera, viewport: CanvasViewport,
        minimumZoom: Float = MIN_ZOOM,
    ): CanvasCamera {
        if (!targetZoom.isFinite()) return camera
        val floor = minimumZoom.coerceIn(0.0001f, MIN_ZOOM)
        val zoom = targetZoom.coerceIn(floor, MAX_ZOOM)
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

    /** Fit-all view: 9% horizontal and 17% vertical breathing room, never above 44%. */
    fun fit(tiles: List<CanvasTile>, viewport: CanvasViewport, paddingPx: Float = FIT_PADDING_PX): CanvasCamera? {
        val valid = tiles.filter { it.valid }
        if (valid.isEmpty()) return null
        val left = valid.minOf { it.left }
        val top = valid.minOf { it.top }
        val right = valid.maxOf { it.right }
        val bottom = valid.maxOf { it.bottom }
        val pad = paddingPx.coerceIn(0f, min(viewport.width, viewport.height) * .35f)
        val availableWidth = (viewport.width - pad * 2f).coerceAtLeast(1f) * FIT_WIDTH_FRACTION
        val availableHeight = (viewport.height - pad * 2f).coerceAtLeast(1f) * FIT_HEIGHT_FRACTION
        val worldWidth = (right - left).coerceAtLeast(1f)
        val worldHeight = (bottom - top).coerceAtLeast(1f)
        val zoom = min(
            availableWidth / (worldWidth * viewport.basePx),
            availableHeight / (worldHeight * viewport.basePx),
        ).coerceAtMost(FIT_MAX_ZOOM)
        return CanvasCamera((left + right) * .5f, (top + bottom) * .5f, zoom)
    }

    /** Center and fit one window with a 91%/83% reading target. */
    fun alignedTo(tile: CanvasTile, viewport: CanvasViewport, paddingPx: Float = FIT_PADDING_PX): CanvasCamera? {
        if (!tile.valid) return null
        val pad = paddingPx.coerceIn(0f, min(viewport.width, viewport.height) * .35f)
        val availableWidth = (viewport.width - pad * 2f).coerceAtLeast(1f) * FIT_WIDTH_FRACTION
        val availableHeight = (viewport.height - pad * 2f).coerceAtLeast(1f) * FIT_HEIGHT_FRACTION
        val zoom = min(
            availableWidth / (tile.width * viewport.basePx),
            availableHeight / (tile.height * viewport.basePx),
        ).coerceIn(MIN_ZOOM, MAX_ZOOM)
        return CanvasCamera(tile.centerX, tile.centerY, zoom)
    }

    fun anchorTarget(anchor: CanvasAnchor, key: String?, committed: List<CanvasTile>,
        viewport: CanvasViewport, paddingPx: Float): CanvasCamera? = when (anchor) {
        CanvasAnchor.FIT -> fit(committed, viewport, paddingPx)
        CanvasAnchor.FOCUS -> committed.firstOrNull { it.key == key }?.let { alignedTo(it, viewport, paddingPx) }
        CanvasAnchor.FREE -> null
    }

    /** Fixed three-column project grid. Neighbours do not move when a slot is removed. */
    fun gridCenter(place: Int): Offset {
        val index = place.coerceAtLeast(0)
        return Offset(
            ((index + 1) % GRID_COLUMNS - 1) * GRID_STEP,
            ((index + 1) / GRID_COLUMNS) * GRID_STEP,
        )
    }

    fun firstFreeGridCenter(tiles: Collection<CanvasTile>): Offset {
        for (place in 0 until 10_000) {
            val center = gridCenter(place)
            if (tiles.none { abs(it.centerX - center.x) < 1f && abs(it.centerY - center.y) < 1f }) return center
        }
        return Offset(0f, (tiles.size / GRID_COLUMNS + 1) * GRID_STEP)
    }

    fun tileSize(edge: Float, aspect: Float): Pair<Float, Float> {
        val safeEdge = edge.coerceIn(MIN_TILE_EDGE, MAX_TILE_EDGE)
        val safeAspect = aspect.takeIf { it.isFinite() && it > 0f }?.coerceIn(.05f, 20f) ?: 1f
        return if (safeAspect >= 1f) safeEdge to safeEdge / safeAspect
        else safeEdge * safeAspect to safeEdge
    }

    fun tileAt(place: Int, aspect: Float, key: String): CanvasTile {
        val center = gridCenter(place)
        val (width, height) = tileSize(DEFAULT_TILE_EDGE, aspect)
        return CanvasTile(key, center.x, center.y, width, height)
    }

    /** Keep the current long edge while adopting the source's new aspect ratio. */
    fun tileWithAspect(tile: CanvasTile, aspect: Float): CanvasTile {
        val (width, height) = tileSize(tile.edge, aspect)
        return tile.copy(width = width, height = height)
    }

    /** Each axis tracks the pointer independently. Thin legacy/cropped tiles don't jump on touch. */
    fun resizeFromDrag(tile: CanvasTile, worldDx: Float, worldDy: Float): CanvasTile {
        if (!tile.valid || !worldDx.isFinite() || !worldDy.isFinite()) return tile
        fun axis(initial: Float, delta: Float): Float =
            if (delta == 0f) initial else (initial + delta).coerceIn(min(initial, MIN_TILE_EDGE), MAX_TILE_EDGE)
        val width = axis(tile.width, worldDx)
        val height = axis(tile.height, worldDy)
        if (width == tile.width && height == tile.height) return tile
        return tile.copy(
            centerX = tile.left + width * .5f, centerY = tile.top + height * .5f,
            width = width, height = height, freeSize = true,
        )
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
/** Linear interpolation used by chrome that must never change measured window geometry. */
internal fun lerpCanvas(a: Float, b: Float, t: Float): Float = a + (b - a) * t

internal val CanvasTile.edge: Float get() = max(width, height)
