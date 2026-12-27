package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.lengsukq.opaldesk.prefs.SavedCanvasCrop

/**
 * Temporary transform of the *existing* app surface, relative to the uncropped tile.
 * A normalized source point u is drawn at scale * u + offset. Never stored in a workspace.
 */
internal data class CanvasCropPreviewPose(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
) {
    fun sourceAt(point: Offset): Offset =
        Offset((point.x - offsetX) / scale, (point.y - offsetY) / scale)

    fun frame(selection: SavedCanvasCrop): Rect = Rect(
        scale * selection.left + offsetX, scale * selection.top + offsetY,
        scale * selection.right + offsetX, scale * selection.bottom + offsetY,
    )

    /** The part of the original image still exposed by the clipped tile. */
    fun visibleSource(): Rect {
        val from = sourceAt(Offset.Zero)
        val to = sourceAt(Offset(1f, 1f))
        return Rect(from.x.coerceIn(0f, 1f), from.y.coerceIn(0f, 1f),
            to.x.coerceIn(0f, 1f), to.y.coerceIn(0f, 1f))
    }
}

/** A local edit; selection is always in original source coordinates, not in display pixels. */
internal data class CanvasCropDraft(
    val selection: SavedCanvasCrop,
    val pose: CanvasCropPreviewPose = CanvasCropPreviewPose(),
) {
    val frame: Rect get() = pose.frame(selection)

    fun withSelection(candidate: SavedCanvasCrop): CanvasCropDraft {
        if (!candidate.valid) return this
        val bounds = pose.visibleSource()
        val width = candidate.right - candidate.left
        val height = candidate.bottom - candidate.top
        val fit = minOf(1f, bounds.width / width, bounds.height / height)
        if (!fit.isFinite() || fit <= 0f) return this
        val w = width * fit
        val h = height * fit
        val cx = (candidate.left + candidate.right) * .5f
        val cy = (candidate.top + candidate.bottom) * .5f
        val x = (cx - w * .5f).coerceIn(bounds.left, maxOf(bounds.left, bounds.right - w))
        val y = (cy - h * .5f).coerceIn(bounds.top, maxOf(bounds.top, bounds.bottom - h))
        val next = SavedCanvasCrop(x, y, minOf(bounds.right, x + w), minOf(bounds.bottom, y + h))
        return if (next.valid) copy(selection = next) else this
    }
}

/** Pointer-pair baseline. Re-evaluate from DOWN rather than integrating per-event rounding. */
internal class CanvasCropPinch(
    private val initial: CanvasCropDraft,
    startCentroid: Offset,
    private val startSpanPx: Float,
) {
    private val anchor = initial.pose.sourceAt(startCentroid)
    private val frame = initial.frame

    fun update(centroid: Offset, spanPx: Float): CanvasCropDraft {
        if (!initial.selection.valid || !anchor.x.isFinite() || !anchor.y.isFinite() ||
            !centroid.x.isFinite() || !centroid.y.isFinite() ||
            !startSpanPx.isFinite() || startSpanPx <= 0f || !spanPx.isFinite() || spanPx <= 0f) return initial
        // A frame must always be filled with real source pixels, even at an image boundary.
        val minScale = maxOf(frame.width, frame.height)
        val maxScale = minOf(MAX_PREVIEW_SCALE,
            minOf(frame.width, frame.height) / CanvasCropGeometry.MIN_EDGE)
        if (!minScale.isFinite() || minScale <= 0f || maxScale < minScale) return initial
        val scale = (initial.pose.scale * (spanPx / startSpanPx)).coerceIn(minScale, maxScale)
        val x = (centroid.x - scale * anchor.x).coerceIn(minOf(frame.left, frame.right - scale), frame.left)
        val y = (centroid.y - scale * anchor.y).coerceIn(minOf(frame.top, frame.bottom - scale), frame.top)
        val pose = CanvasCropPreviewPose(scale, x, y)
        val a = pose.sourceAt(frame.topLeft)
        val b = pose.sourceAt(frame.bottomRight)
        val region = SavedCanvasCrop(a.x.coerceIn(0f, 1f), a.y.coerceIn(0f, 1f),
            b.x.coerceIn(0f, 1f), b.y.coerceIn(0f, 1f))
        return if (region.valid) CanvasCropDraft(region, pose) else initial
    }

    private companion object {
        const val MAX_PREVIEW_SCALE = 8f
    }
}

/** Normalized bounds of a centered aspect-fit input before the canvas draw transform. */
internal object CanvasCropSourceBounds {
    private val FULL = Rect(0f, 0f, 1f, 1f)

    fun fitted(frameWidth: Float, frameHeight: Float, sourceAspect: Float, containsLetterbox: Boolean): Rect {
        if (!containsLetterbox || !frameWidth.isFinite() || frameWidth <= 0f ||
            !frameHeight.isFinite() || frameHeight <= 0f || !sourceAspect.isFinite() || sourceAspect <= 0f) return FULL
        val outer = frameWidth / frameHeight
        val w = minOf(1f, sourceAspect / outer)
        val h = minOf(1f, outer / sourceAspect)
        return Rect((1f - w) * .5f, (1f - h) * .5f, (1f + w) * .5f, (1f + h) * .5f)
    }

    /**
     * Destination bounds for a Canvas source. Like DeX, a free-sized unpinned window fills its
     * frame when the app cannot reflow. Only an explicit fixed resolution or a crop keeps the
     * source aspect and its inert letterbox.
     */
    fun destination(
        frameWidth: Float, frameHeight: Float, aspect: Float, freeSize: Boolean,
        cropped: Boolean, sourceBounds: Rect,
    ): Rect = fitted(frameWidth, frameHeight, aspect,
        freeSize && (cropped || sourceBounds.width < 1f || sourceBounds.height < 1f))
}
