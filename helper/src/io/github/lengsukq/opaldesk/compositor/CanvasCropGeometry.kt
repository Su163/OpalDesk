package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.SavedCanvasCrop

/** Pure crop editing geometry. */
internal object CanvasCropGeometry {
    const val LEFT = 1
    const val TOP = 2
    const val RIGHT = 4
    const val BOTTOM = 8
    const val MOVE = 16
    const val DRAW = 32
    const val MIN_EDGE = .025f

    fun hit(crop: SavedCanvasCrop, x: Float, y: Float, toleranceX: Float, toleranceY: Float): Int {
        if (x < crop.left - toleranceX || x > crop.right + toleranceX ||
            y < crop.top - toleranceY || y > crop.bottom + toleranceY) return DRAW
        var edges = 0
        val left = kotlin.math.abs(x - crop.left)
        val right = kotlin.math.abs(x - crop.right)
        val top = kotlin.math.abs(y - crop.top)
        val bottom = kotlin.math.abs(y - crop.bottom)
        if (minOf(left, right) <= toleranceX) edges = edges or if (left < right) LEFT else RIGHT
        if (minOf(top, bottom) <= toleranceY) edges = edges or if (top < bottom) TOP else BOTTOM
        return if (edges == 0) MOVE else edges
    }

    fun drag(crop: SavedCanvasCrop, handle: Int, fromX: Float, fromY: Float, x: Float, y: Float,
        aspectRatio: Float = 0f,
    ): SavedCanvasCrop {
        if (!crop.valid || !x.isFinite() || !y.isFinite() || !fromX.isFinite() || !fromY.isFinite()) return crop
        val dx = x - fromX
        val dy = y - fromY
        if (handle == MOVE) {
            return normalized(crop.left + dx, crop.top + dy, crop.right + dx, crop.bottom + dy, 0f, crop)
        }
        if (aspectRatio.isFinite() && aspectRatio > 0f) {
            return dragLocked(crop, handle, fromX, fromY, dx, dy, aspectRatio)
        }
        if (handle == DRAW) {
            return normalized(minOf(fromX, x), minOf(fromY, y), maxOf(fromX, x), maxOf(fromY, y), 0f, crop)
        }
        var left = crop.left
        var top = crop.top
        var right = crop.right
        var bottom = crop.bottom
        if (handle and LEFT != 0) left = (left + dx).coerceIn(0f, (right - MIN_EDGE).coerceAtLeast(0f))
        if (handle and RIGHT != 0) right = (right + dx).coerceIn((left + MIN_EDGE).coerceAtMost(1f), 1f)
        if (handle and TOP != 0) top = (top + dy).coerceIn(0f, (bottom - MIN_EDGE).coerceAtLeast(0f))
        if (handle and BOTTOM != 0) bottom = (bottom + dy).coerceIn((top + MIN_EDGE).coerceAtMost(1f), 1f)
        return normalized(left, top, right, bottom, 0f, crop)
    }

    /** Locked handles resize about the opposite corner, or opposite edge's midpoint. */
    private fun dragLocked(
        crop: SavedCanvasCrop, handle: Int, startX: Float, startY: Float,
        dx: Float, dy: Float, aspect: Float,
    ): SavedCanvasCrop {
        val draw = handle == DRAW
        val horizontal = when {
            draw -> if (dx < 0f) -1 else 1
            handle and LEFT != 0 -> -1
            handle and RIGHT != 0 -> 1
            else -> 0
        }
        val vertical = when {
            draw -> if (dy < 0f) -1 else 1
            handle and TOP != 0 -> -1
            handle and BOTTOM != 0 -> 1
            else -> 0
        }
        val ax = if (draw) startX.coerceIn(0f, 1f) else anchor(crop.left, crop.right, horizontal)
        val ay = if (draw) startY.coerceIn(0f, 1f) else anchor(crop.top, crop.bottom, vertical)
        val addX = horizontal * dx
        val addY = vertical * dy * aspect
        val delta = if (horizontal != 0 && (vertical == 0 || kotlin.math.abs(addX) >= kotlin.math.abs(addY)))
            addX else addY
        val wanted = (if (draw) 0f else crop.right - crop.left) + delta
        val maxWidth = minOf(available(ax, horizontal), available(ay, vertical) * aspect)
        val minWidth = maxOf(MIN_EDGE, MIN_EDGE * aspect)
        if (maxWidth < minWidth) return crop
        val w = wanted.coerceIn(minWidth, maxWidth)
        val h = w / aspect
        val x = edge(ax, w, horizontal)
        val y = edge(ay, h, vertical)
        val candidate = SavedCanvasCrop(x.coerceAtLeast(0f), y.coerceAtLeast(0f),
            (x + w).coerceAtMost(1f), (y + h).coerceAtMost(1f))
        return candidate.takeIf { it.valid } ?: crop
    }

    private fun anchor(a: Float, b: Float, direction: Int): Float = when (direction) {
        -1 -> b
        1 -> a
        else -> (a + b) * .5f
    }

    private fun available(anchor: Float, direction: Int): Float = when (direction) {
        -1 -> anchor
        1 -> 1f - anchor
        else -> 2f * minOf(anchor, 1f - anchor)
    }

    private fun edge(anchor: Float, length: Float, direction: Int): Float = when (direction) {
        -1 -> anchor - length
        1 -> anchor
        else -> anchor - length * .5f
    }

    /** Fit a crop to a normalized aspect ratio (width / height after the source aspect is applied). */
    fun fit(crop: SavedCanvasCrop, aspectRatio: Float): SavedCanvasCrop {
        if (!aspectRatio.isFinite() || aspectRatio <= 0f) return crop
        val maxHeight = minOf(1f, 1f / aspectRatio)
        val minHeight = minOf(maxHeight, maxOf(MIN_EDGE, MIN_EDGE / aspectRatio))
        val width = crop.right - crop.left
        var height = (width / aspectRatio).coerceIn(minHeight, maxHeight)
        val fittedWidth = (height * aspectRatio).coerceAtMost(1f)
        height = (fittedWidth / aspectRatio).coerceIn(minHeight, maxHeight)
        val centerX = (crop.left + crop.right) * .5f
        val centerY = (crop.top + crop.bottom) * .5f
        val left = (centerX - fittedWidth * .5f).coerceIn(0f, 1f - fittedWidth)
        val top = (centerY - height * .5f).coerceIn(0f, 1f - height)
        return SavedCanvasCrop(left, top, left + fittedWidth, top + height)
    }

    /** Pull near edges to the thirds, centre or outer boundary without changing the handle. */
    fun snap(crop: SavedCanvasCrop, threshold: Float): SavedCanvasCrop {
        if (!threshold.isFinite() || threshold <= 0f) return crop
        val stops = floatArrayOf(0f, 1f / 3f, .5f, 2f / 3f, 1f)
        fun nearest(value: Float): Float = stops.minByOrNull { kotlin.math.abs(it - value) } ?: value
        val left = nearest(crop.left).takeIf { kotlin.math.abs(it - crop.left) <= threshold } ?: crop.left
        val right = nearest(crop.right).takeIf { kotlin.math.abs(it - crop.right) <= threshold } ?: crop.right
        val top = nearest(crop.top).takeIf { kotlin.math.abs(it - crop.top) <= threshold } ?: crop.top
        val bottom = nearest(crop.bottom).takeIf { kotlin.math.abs(it - crop.bottom) <= threshold } ?: crop.bottom
        if (right - left < MIN_EDGE || bottom - top < MIN_EDGE) return crop
        return SavedCanvasCrop(left, top, right, bottom)
    }

    /** Spreading two fingers shrinks the selected region and zooms into the source image. */
    fun pinch(crop: SavedCanvasCrop, spanFactor: Float): SavedCanvasCrop {
        if (!spanFactor.isFinite() || spanFactor <= 0f) return crop
        val width = (crop.right - crop.left).coerceAtLeast(MIN_EDGE)
        val height = (crop.bottom - crop.top).coerceAtLeast(MIN_EDGE)
        val targetWidth = (width / spanFactor).coerceIn(MIN_EDGE, 1f)
        val targetHeight = (height / spanFactor).coerceIn(MIN_EDGE, 1f)
        val centerX = (crop.left + crop.right) * .5f
        val centerY = (crop.top + crop.bottom) * .5f
        return normalized(
            centerX - targetWidth * .5f, centerY - targetHeight * .5f,
            centerX + targetWidth * .5f, centerY + targetHeight * .5f, 0f, crop,
        )
    }

    private fun normalized(left: Float, top: Float, right: Float, bottom: Float,
        aspectRatio: Float, fallback: SavedCanvasCrop,
    ): SavedCanvasCrop {
        var width = (right - left).coerceIn(MIN_EDGE, 1f)
        var height = (bottom - top).coerceIn(MIN_EDGE, 1f)
        var centerX = (left + right) * .5f
        var centerY = (top + bottom) * .5f
        if (aspectRatio > 0f && aspectRatio.isFinite()) {
            width = (height * aspectRatio).coerceIn(MIN_EDGE, 1f)
            height = (width / aspectRatio).coerceIn(MIN_EDGE, 1f)
        }
        centerX = centerX.coerceIn(width * .5f, 1f - width * .5f).takeIf { it.isFinite() }
            ?: ((fallback.left + fallback.right) * .5f)
        centerY = centerY.coerceIn(height * .5f, 1f - height * .5f).takeIf { it.isFinite() }
            ?: ((fallback.top + fallback.bottom) * .5f)
        return SavedCanvasCrop(
            (centerX - width * .5f).coerceIn(0f, 1f - width),
            (centerY - height * .5f).coerceIn(0f, 1f - height),
            (centerX + width * .5f).coerceIn(width, 1f),
            (centerY + height * .5f).coerceIn(height, 1f),
        )
    }
}
