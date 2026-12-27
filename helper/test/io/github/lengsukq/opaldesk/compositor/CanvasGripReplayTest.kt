package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasGripReplayTest {
    @Test fun onlySameTimedPhysicalContactCanBeForwarded() {
        fun valid(stamp: Long = 101, up: Long = 150, device: Boolean = true,
            id: Boolean = true, sourceAndTool: Boolean = true) =
            CanvasGripPending.sameSingleTap(101, stamp, 103, up, 500, device, id, sourceAndTool)
        assertTrue(valid())
        assertFalse(valid(stamp = 102))
        assertFalse(valid(up = 102))
        assertFalse(valid(up = 603))
        assertFalse(valid(device = false))
        assertFalse(valid(id = false))
        assertFalse(valid(sourceAndTool = false))
    }

    @Test fun replacementRelayoutCropAndNewProjectionCannotStealDeferredTap() {
        val token = Any()
        val inverse = CanvasInputInverse(2f, 0f, 0f, 1.5f)
        fun hit(owner: Any = token, crop: Int = 20, w: Int = 200, h: Int = 800,
            projection: CanvasInputInverse = inverse) =
            CanvasGripHit(Offset(50f, 60f), w, h, projection, CanvasGripSurface(owner, crop) { false })
        val start = hit()
        assertTrue(start.sameSurface(hit()))
        assertFalse(start.sameSurface(hit(owner = Any())))
        assertFalse(start.sameSurface(hit(crop = 21)))
        assertFalse(start.sameSurface(hit(w = 201)))
        assertFalse(start.sameSurface(hit(h = 801)))
        assertFalse(start.sameSurface(hit(projection = inverse.copy(yy = 2f))))
    }
}
