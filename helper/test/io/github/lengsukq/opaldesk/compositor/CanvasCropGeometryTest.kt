package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.SavedCanvasCrop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasCropGeometryTest {
    private val crop = SavedCanvasCrop(.2f, .2f, .8f, .8f)

    @Test fun hitDistinguishesCornersAndEdgesFromContent() {
        assertEquals(CanvasCropGeometry.LEFT or CanvasCropGeometry.TOP,
            CanvasCropGeometry.hit(crop, .2f, .2f, .01f, .01f))
        assertEquals(CanvasCropGeometry.RIGHT, CanvasCropGeometry.hit(crop, .8f, .5f, .01f, .01f))
        assertEquals(CanvasCropGeometry.MOVE, CanvasCropGeometry.hit(crop, .5f, .5f, .01f, .01f))
        assertEquals(CanvasCropGeometry.DRAW, CanvasCropGeometry.hit(crop, .05f, .05f, .01f, .01f))
    }

    @Test fun dragClampsToTheSourceAndNeverInvertsTheSelection() {
        val moved = CanvasCropGeometry.drag(crop, CanvasCropGeometry.LEFT, .2f, .5f, .95f, .5f)
        assertTrue(moved.right - moved.left >= CanvasCropGeometry.MIN_EDGE - .001f)
        assertTrue(moved.valid)
        val drawn = CanvasCropGeometry.drag(crop, CanvasCropGeometry.DRAW, .1f, .1f, .9f, .7f)
        assertEquals(.1f, drawn.left, .001f)
        assertEquals(.7f, drawn.bottom, .001f)
    }

    @Test fun moveKeepsTheSelectionSize() {
        val moved = CanvasCropGeometry.drag(crop, CanvasCropGeometry.MOVE, .5f, .5f, .55f, .53f)
        assertEquals(crop.right - crop.left, moved.right - moved.left, .001f)
        assertEquals(crop.bottom - crop.top, moved.bottom - moved.top, .001f)
        assertTrue(moved.valid)
    }

    @Test fun ratioFitKeepsTheSelectionCentredAndProducesTheRequestedAspect() {
        val fitted = CanvasCropGeometry.fit(crop, 16f / 9f)
        assertEquals(16f / 9f, (fitted.right - fitted.left) / (fitted.bottom - fitted.top), .001f)
        assertEquals((crop.left + crop.right) * .5f, (fitted.left + fitted.right) * .5f, .001f)
        assertTrue(fitted.valid)
    }

    @Test fun snapPullsNearEdgesToCentreAndBoundaries() {
        val near = SavedCanvasCrop(.02f, .48f, .98f, .7f)
        val snapped = CanvasCropGeometry.snap(near, .03f)
        assertEquals(0f, snapped.left, .001f)
        assertEquals(.5f, snapped.top, .001f)
        assertEquals(1f, snapped.right, .001f)
        assertEquals(.7f, snapped.bottom, .001f)
    }

    @Test fun pinchShrinksAroundTheSameCentre() {
        val pinched = CanvasCropGeometry.pinch(crop, 2f)
        assertEquals((crop.left + crop.right) * .5f, (pinched.left + pinched.right) * .5f, .001f)
        assertEquals(.3f, pinched.right - pinched.left, .001f)
        assertEquals(.3f, pinched.bottom - pinched.top, .001f)
        assertTrue(pinched.valid)
    }
}
