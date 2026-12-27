package io.github.lengsukq.opaldesk.prefs

/** One window's portable world rectangle; identity is the same geometry key used by every mode. */
data class SavedCanvasCrop(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    val valid: Boolean
        get() = left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite() &&
            left >= 0f && top >= 0f && right <= 1f && bottom <= 1f &&
            right - left >= .024f && bottom - top >= .024f

    fun aspectRatio(sourceAspect: Float): Float =
        sourceAspect * (right - left) / (bottom - top)
}

data class SavedCanvasTile(
    val key: String,
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float,
    val crop: SavedCanvasCrop? = null,
    val freeSize: Boolean = false,
)

data class SavedCanvasCamera(
    val centerX: Float = 500f,
    val centerY: Float = 500f,
    val zoom: Float = 1f,
)

/** FREE keeps the explicit camera; FOCUS/FIT recompute after rotation or a viewport change. */
enum class SavedCanvasAnchor { FREE, FOCUS, FIT }

data class SavedCanvasWorkspace(
    val tiles: List<SavedCanvasTile> = emptyList(),
    val zOrder: List<String> = emptyList(),
    val camera: SavedCanvasCamera = SavedCanvasCamera(),
    val anchor: SavedCanvasAnchor = SavedCanvasAnchor.FREE,
)

internal object CanvasWorkspaceCodec {
    const val MAX_TILES = 64
    const val MAX_ABS_COORD = 1_000_000f
    const val MIN_TILE_EDGE = 1f
    const val MAX_TILE_EDGE = 500_000f
    private const val MIN_ZOOM = .06f
    private const val MAX_ZOOM = 5f

    private fun SavedCanvasTile.valid(): Boolean =
        key.length in 1..256 && centerX.isFinite() && centerY.isFinite() &&
            width.isFinite() && height.isFinite() &&
            width in MIN_TILE_EDGE..MAX_TILE_EDGE && height in MIN_TILE_EDGE..MAX_TILE_EDGE &&
            centerX in -MAX_ABS_COORD..MAX_ABS_COORD && centerY in -MAX_ABS_COORD..MAX_ABS_COORD

    /**
     * Corrupt tiles are dropped, never allowed to resurrect a window that is no longer a member.
     * Missing tiles are legal: the restore path seeds them from the ordinary window geometry.
     */
    fun sanitize(raw: SavedCanvasWorkspace, keys: Set<String>, focusKey: String?): SavedCanvasWorkspace? {
        if (raw.tiles.size > MAX_TILES) return null
        val tiles = raw.tiles.asSequence().filter { it.key in keys && it.valid() }.distinctBy { it.key }
            .map { tile -> tile.takeUnless { it.crop?.valid == false } ?: tile.copy(crop = null) }
            .toList()
        val tileKeys = tiles.mapTo(linkedSetOf()) { it.key }
        val ordered = raw.zOrder.asSequence().filter { it in tileKeys }.distinct().toList()
        val zOrder = ordered + tileKeys.filterNot { it in ordered }
        val camera = if (raw.camera.centerX.isFinite() && raw.camera.centerY.isFinite() && raw.camera.zoom.isFinite()) {
            raw.camera.copy(
                centerX = raw.camera.centerX.coerceIn(-MAX_ABS_COORD, MAX_ABS_COORD),
                centerY = raw.camera.centerY.coerceIn(-MAX_ABS_COORD, MAX_ABS_COORD),
                zoom = raw.camera.zoom.coerceIn(MIN_ZOOM, MAX_ZOOM),
            )
        } else {
            SavedCanvasCamera()
        }
        val anchor = if (raw.anchor == SavedCanvasAnchor.FOCUS && focusKey == null) {
            SavedCanvasAnchor.FREE
        } else raw.anchor
        return raw.copy(tiles = tiles, zOrder = zOrder, camera = camera, anchor = anchor)
    }
}
