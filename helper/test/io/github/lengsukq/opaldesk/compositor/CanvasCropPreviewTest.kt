package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.lengsukq.opaldesk.prefs.SavedCanvasCrop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasCropPreviewTest {
    private val initial = CanvasCropDraft(SavedCanvasCrop(.18f, .24f, .78f, .76f))
    private val epsilon = .00001f

    @Test fun pinchKeepsAllFourScreenEdgesAndFollowsTheTwoFingerCentroid() {
        val start = Offset(.47f, .45f)
        val end = Offset(.55f, .42f)
        val output = CanvasCropPinch(initial, start, 100f).update(end, 170f)
        assertRect(initial.frame, output.frame)
        assertPoint(initial.pose.sourceAt(start), output.pose.sourceAt(end))
        assertEquals(1.7f, output.pose.scale, epsilon)
        assertNotEquals(initial.selection, output.selection)
    }

    @Test fun translatingBothFingersWithoutSpreadingMovesContentNotFrame() {
        val output = CanvasCropPinch(initial, Offset(.4f, .4f), 120f)
            .update(Offset(.5f, .34f), 120f)
        assertRect(initial.frame, output.frame)
        assertEquals(.1f, output.pose.offsetX, epsilon)
        assertEquals(-.06f, output.pose.offsetY, epsilon)
        assertEquals(initial.selection.left - .1f, output.selection.left, epsilon)
        assertEquals(initial.selection.top + .06f, output.selection.top, epsilon)
    }

    @Test fun secondPinchStartsFromLastPoseAndNeverSnapsBackToOriginal() {
        val first = CanvasCropPinch(initial, Offset(.4f, .4f), 80f)
            .update(Offset(.5f, .53f), 90f)
        val anchor = Offset(.6f, .55f)
        val next = CanvasCropPinch(first, anchor, 76f)
        val atStart = next.update(anchor, 76f)
        assertRect(first.frame, atStart.frame)
        assertEquals(first.pose.scale, atStart.pose.scale, epsilon)
        assertEquals(first.pose.offsetX, atStart.pose.offsetX, epsilon)
        assertEquals(first.pose.offsetY, atStart.pose.offsetY, epsilon)
        val end = next.update(anchor, 100f)
        assertRect(first.frame, end.frame)
        assertTrue(end.pose.scale > first.pose.scale)
    }

    @Test fun pinchLimitsCoverFrameWithoutExposingOutsideSourcePixels() {
        val gesture = CanvasCropPinch(initial, Offset(.5f, .5f), 100f)
        for (x in listOf(-8f, .35f, .5f, 9f)) for (y in listOf(-5f, .55f, 6f)) {
            for (span in listOf(1f, 100f, 20_000f)) {
                val out = gesture.update(Offset(x, y), span)
                assertTrue(out.selection.valid)
                assertRect(initial.frame, out.frame)
                assertTrue(out.pose.scale <= 8f)
                assertTrue(out.selection.right - out.selection.left >= CanvasCropGeometry.MIN_EDGE - epsilon)
                assertTrue(out.selection.bottom - out.selection.top >= CanvasCropGeometry.MIN_EDGE - epsilon)
            }
        }
    }

    @Test fun malformedSamplesCannotCorruptTheCurrentSelection() {
        val gesture = CanvasCropPinch(initial, Offset(.5f, .5f), 100f)
        assertEquals(initial, gesture.update(Offset.Zero, Float.NaN))
        assertEquals(initial, gesture.update(Offset(Float.POSITIVE_INFINITY, 0f), 10f))
        assertEquals(initial, CanvasCropPinch(initial, Offset.Zero, 0f).update(Offset.Zero, 10f))
    }

    @Test fun newSelectionStaysWithinVisiblePartOfTheImageAfterPanningAndZooming() {
        val out = CanvasCropPinch(initial, Offset(.5f, .5f), 100f)
            .update(Offset(.54f, .58f), 250f)
        val expanded = out.withSelection(SavedCanvasCrop())
        assertTrue(expanded.selection.valid)
        assertTrue(expanded.frame.left >= -epsilon && expanded.frame.top >= -epsilon)
        assertTrue(expanded.frame.right <= 1f + epsilon && expanded.frame.bottom <= 1f + epsilon)
        assertEquals(expanded.pose, out.pose)
        val moved = expanded.withSelection(SavedCanvasCrop(.88f, .89f, .95f, .96f))
        assertTrue(moved.selection.valid)
        assertTrue(moved.frame.right <= 1f + epsilon && moved.frame.bottom <= 1f + epsilon)
    }

    @Test fun sourceBoundsExcludePinnedLetterboxingButNotUnpinnedCanvases() {
        assertRect(Rect(.21875f, 0f, .78125f, 1f),
            CanvasCropSourceBounds.fitted(1000f, 1000f, 9f / 16f, true))
        assertRect(Rect(0f, .21875f, 1f, .78125f),
            CanvasCropSourceBounds.fitted(1000f, 1000f, 16f / 9f, true))
        assertRect(Rect(0f, 0f, 1f, 1f), CanvasCropSourceBounds.fitted(500f, 1000f, 1f, false))
        assertRect(Rect(0f, 0f, 1f, 1f), CanvasCropSourceBounds.fitted(0f, 1000f, 1f, true))
    }

    @Test fun freeCanvasDestinationFillsLikeDeXUnlessPinnedOrCropped() {
        val full = Rect(0f, 0f, 1f, 1f)
        val pinned = CanvasCropSourceBounds.fitted(1000f, 1000f, 9f / 16f, true)
        assertRect(full, CanvasCropSourceBounds.destination(1000f, 1000f, 9f / 16f, true, false, full))
        assertRect(pinned, CanvasCropSourceBounds.destination(1000f, 1000f, 9f / 16f, true, false, pinned))
        assertRect(pinned, CanvasCropSourceBounds.destination(1000f, 1000f, 9f / 16f, true, true, full))
        assertRect(full, CanvasCropSourceBounds.destination(1000f, 1000f, 9f / 16f, false, false, pinned))
    }

    @Test fun ratioLockedHorizontalHandleChangesWidthAndKeepsTheOtherEdgeFixed() {
        val square = SavedCanvasCrop(.2f, .2f, .8f, .8f)
        val out = CanvasCropGeometry.drag(square, CanvasCropGeometry.RIGHT, .8f, .5f, .64f, .54f, 1f)
        assertTrue(out.valid)
        assertEquals(.2f, out.left, epsilon)
        assertEquals(.64f, out.right, epsilon)
        assertEquals(.5f, (out.top + out.bottom) / 2f, epsilon)
        assertEquals(out.right - out.left, out.bottom - out.top, epsilon)
    }

    @Test fun ratioLockedCornerAndNewBoxPinToTheAnchorAndStayInBounds() {
        val square = SavedCanvasCrop(.2f, .2f, .8f, .8f)
        val resized = CanvasCropGeometry.drag(square, CanvasCropGeometry.LEFT or CanvasCropGeometry.TOP,
            .2f, .2f, .34f, .31f, 1f)
        assertTrue(resized.valid)
        assertEquals(.8f, resized.right, epsilon)
        assertEquals(.8f, resized.bottom, epsilon)
        assertEquals(.34f, resized.left, epsilon)
        val fresh = CanvasCropGeometry.drag(square, CanvasCropGeometry.DRAW, .5f, .7f, 0f, .9f, 1.5f)
        assertTrue(fresh.valid)
        assertEquals(.5f, fresh.right, epsilon)
        assertEquals(.7f, fresh.top, epsilon)
        assertEquals(1.5f, (fresh.right - fresh.left) / (fresh.bottom - fresh.top), epsilon)
    }

    @Test fun oldMinimumAtImageEdgeCanBeGrabbedWithoutInvalidClamp() {
        val old = SavedCanvasCrop(0f, 0f, .0245f, .0245f)
        assertTrue(old.valid)
        val next = CanvasCropGeometry.drag(old, CanvasCropGeometry.LEFT or CanvasCropGeometry.TOP,
            0f, 0f, 1f, 1f)
        assertTrue(next.valid)
        assertFalse(next.left.isNaN())
    }

    @Test fun movingWhileSnappedDoesNotResizeOrMoveTheOppositeEdgeOfALeftResize() {
        val crop = SavedCanvasCrop(.32f,.27f,.68f,.79f)
        val moved = snapDraggedCrop(crop, CanvasCropGeometry.MOVE, .025f, .01f)
        assertEquals(crop.right - crop.left, moved.right - moved.left, epsilon)
        assertEquals(crop.bottom - crop.top, moved.bottom - moved.top, epsilon)
        val snapped = snapDraggedCrop(crop, CanvasCropGeometry.LEFT, .025f, .025f)
        assertEquals(1f / 3f, snapped.left, epsilon)
        assertEquals(crop.right, snapped.right, epsilon)
        assertEquals(crop.top, snapped.top, epsilon)
        assertEquals(crop.bottom, snapped.bottom, epsilon)
    }

    @Test fun fixedAspectCornerSnapsWithoutDriftingItsOppositeCorner() {
        val crop = SavedCanvasCrop(.2f, .184f, .677f, .661f)
        val handle = CanvasCropGeometry.RIGHT or CanvasCropGeometry.BOTTOM
        val out = snapDraggedCrop(crop, handle, .024f, .024f, 1f)
        assertEquals(crop.left, out.left, epsilon)
        assertEquals(crop.top, out.top, epsilon)
        assertEquals(2f / 3f, out.bottom, epsilon)
        assertEquals(out.right - out.left, out.bottom - out.top, epsilon)
        val from = Offset(crop.left, crop.top)
        assertEquals(out, snapDraggedCrop(crop, CanvasCropGeometry.DRAW, .024f, .024f, 1f, from))
    }

    @Test fun blankMatteRejectsRedrawButEdgeHandlesRemainReachable() {
        val tile = Rect(20f, 10f, 120f, 110f)
        val blank = Offset(118f, 18f)
        assertFalse(canStartCropStroke(tile, blank, Offset(1.2f, .4f), CanvasCropGeometry.DRAW, 10f))
        assertTrue(canStartCropStroke(tile, blank, Offset(.85f, .08f), CanvasCropGeometry.DRAW, 10f))
        val justOutside = Offset(125f, 60f)
        assertFalse(canStartCropStroke(tile, justOutside, Offset(.95f, .6f), CanvasCropGeometry.DRAW, 10f))
        assertTrue(canStartCropStroke(tile, justOutside, Offset(1.02f, .6f), CanvasCropGeometry.RIGHT, 10f))
    }

    private fun assertPoint(a: Offset, b: Offset) {
        assertEquals(a.x, b.x, epsilon)
        assertEquals(a.y, b.y, epsilon)
    }

    private fun assertRect(a: Rect, b: Rect) {
        assertPoint(a.topLeft, b.topLeft)
        assertPoint(a.bottomRight, b.bottomRight)
    }
}
