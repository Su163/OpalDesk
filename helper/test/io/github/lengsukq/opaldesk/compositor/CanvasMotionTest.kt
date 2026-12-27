package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasMotionTest {
    private val origin = CanvasCamera(100f, 200f, 1f)

    @Test fun cameraConvergesWithoutOvershootingAnyAxis() {
        val target = CanvasCamera(500f, -300f, 2f)
        val motion = CanvasCameraMotion(origin)
        motion.retarget(target)
        var previous = motion.pose
        repeat(180) {
            motion.advance(1f / 60f, 340f)
            val pose = motion.pose
            assertTrue(pose.centerX in previous.centerX..target.centerX + .001f)
            assertTrue(pose.centerY in target.centerY - .001f..previous.centerY)
            assertTrue(pose.zoom >= previous.zoom - .0001f)
            assertTrue(pose.zoom <= target.zoom + .0001f)
            previous = pose
        }
        assertTrue(motion.isSettled)
        assertEquals(target.centerX, motion.pose.centerX, .001f)
        assertEquals(target.centerY, motion.pose.centerY, .001f)
        assertEquals(target.zoom, motion.pose.zoom, .001f)
    }

    @Test fun retargetKeepsCurrentPoseAndVelocity() {
        val motion = CanvasCameraMotion(origin)
        motion.retarget(CanvasCamera(800f, 200f, 1.8f))
        repeat(4) { motion.advance(1f / 60f, 340f) }
        val before = motion.pose
        motion.retarget(CanvasCamera(-400f, 900f, .5f))
        assertEquals(before, motion.pose)
        val after = motion.advance(1f / 120f, 340f)
        assertTrue(after)
        // Retargeting keeps momentum; reversal takes a few frames instead of snapping direction.
        assertTrue(motion.pose.centerX > before.centerX)
        repeat(30) { motion.advance(1f / 120f, 340f) }
        assertTrue(motion.pose.centerX < before.centerX)
    }

    @Test fun sixtyAndOneTwentyHertzAgreeAtTheSameTime() {
        val target = CanvasCamera(900f, -200f, 3f)
        val standard = CanvasCameraMotion(origin).also { it.retarget(target) }
        val high = CanvasCameraMotion(origin).also { it.retarget(target) }
        repeat(18) { standard.advance(1f / 60f, 340f) }
        repeat(36) { high.advance(1f / 120f, 340f) }
        assertEquals(standard.pose.centerX, high.pose.centerX, .05f)
        assertEquals(standard.pose.centerY, high.pose.centerY, .05f)
        assertEquals(standard.pose.zoom, high.pose.zoom, .002f)
    }

    @Test fun frameGapIsClampedAndZeroTimeDoesNotMove() {
        val a = CanvasCameraMotion(origin).also { it.retarget(CanvasCamera(500f, 200f, 1f)) }
        val b = CanvasCameraMotion(origin).also { it.retarget(CanvasCamera(500f, 200f, 1f)) }
        a.advance(CanvasCameraMotion.MAX_FRAME_GAP_S, 340f)
        b.advance(5f, 340f)
        assertEquals(a.pose.centerX, b.pose.centerX, .0001f)
        val motion = CanvasCameraMotion(origin)
        motion.retarget(CanvasCamera(500f, 200f, 1f))
        val before = motion.pose
        assertTrue(motion.advance(0f, 340f))
        assertEquals(before, motion.pose)
    }

    @Test fun settledCameraDoesNotRequestMoreFrames() {
        val motion = CanvasCameraMotion(origin)
        assertTrue(motion.isSettled)
        assertFalse(motion.advance(1f / 60f, 340f))
        motion.snap(origin)
        assertTrue(motion.isSettled)
    }

    @Test fun invalidTargetsAndSnapDoNotPoisonTheSpring() {
        val motion = CanvasCameraMotion(origin)
        motion.retarget(CanvasCamera(Float.NaN, 0f, 1f))
        assertEquals(origin, motion.pose)
        motion.snap(CanvasCamera(10f, 20f, .5f))
        assertEquals(10f, motion.pose.centerX, .001f)
        assertTrue(motion.isSettled)
    }
}
