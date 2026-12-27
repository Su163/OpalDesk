package io.github.lengsukq.opaldesk.compositor

import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class StageSwitchMotionPolicyTest {
    @Test fun noSnapshotReadsWhenMotionIsDisabledOrUnderMemoryPressure() {
        assertFalse(StageSwitchMotionPolicy.enabled(0, 1f))
        assertFalse(StageSwitchMotionPolicy.enabled(100, 0f))
        assertFalse(StageSwitchMotionPolicy.enabled(100, Float.NaN))
        assertTrue(StageSwitchMotionPolicy.enabled(100, .5f))
        assertEquals(0L, StageSwitchMotionPolicy.captureBudgetMs(false, 0))
        assertEquals(0L, StageSwitchMotionPolicy.captureBudgetMs(true, 2))
        assertTrue(StageSwitchMotionPolicy.captureBudgetMs(true, 0) in 1L..50L)
    }

    @Test fun thumbnailRemainsVisibleOnTheRailButNeverAtPortraitOrLandscapeWindowSize() {
        val opacity = StageSwitchMotionPolicy::snapshotOpacity
        assertEquals(1f, opacity(86, 192, 86f, 192f), .001f)
        assertEquals(0f, opacity(86, 192, 576f, 1160f), .001f)
        assertEquals(0f, opacity(192, 86, 1160f, 576f), .001f)
        assertEquals(1f, opacity(576, 1280, 576f, 1160f), .001f)
        assertEquals(1f, opacity(1280, 576, 1160f, 576f), .001f)
        assertEquals(0f, opacity(0, 192, 576f, 1160f), .001f)
    }

    @Test fun qualityFadesGraduallyAndContentScaleFitDoesNotStretchAChangedAspectRatio() {
        val opacity = StageSwitchMotionPolicy::snapshotOpacity
        val samples = (100..240 step 10).map { opacity(100, 100, it.toFloat(), 400f) }
        assertEquals(1f, samples.first(), .001f)
        assertTrue(samples.zipWithNext().all { (a, b) -> b <= a })
        assertTrue(samples.any { it in .01f.. .99f })
        assertEquals(0f, samples.last(), .001f)
        assertEquals(1f, opacity(1200, 400, 500f, 1000f), .001f)
    }

    @Test fun aConfirmedLiveFrameCanReplaceThePlaceholderBeforeGeometrySettles() {
        assertTrue(StageSwitchMotionPolicy.shouldFadeToLive(false, 0f))
        assertTrue(StageSwitchMotionPolicy.shouldFadeToLive(true, 1f))
        assertFalse(StageSwitchMotionPolicy.shouldFadeToLive(false, 1f))
    }

    @Test fun retargetKeepsCurrentPoseAndVelocityRatherThanRestartingAtTheThumbnail() {
        val origin = StageGhostPose(0f, 0f, 110f, 150f, 1f)
        val goal = StageGhostPose(560f, 250f, 580f, 410f, 1f)
        val motion = StageGhostMotion(origin)
        repeat(4) { motion.advance(goal, .017f, 280f) }
        val before = motion.pose
        assertTrue(before.x in 80f..500f)
        assertEquals(before.x, motion.advance(origin, 0f, 280f).x, .001f)
        assertTrue(motion.advance(origin, .001f, 280f).x > before.x)
        repeat(30) { motion.advance(origin, .017f, 280f) }
        assertTrue(StageGhostMotion.settled(motion.pose, origin))
    }

    @Test fun motionClocksAt60HzAnd120HzAgreeAtTheSameElapsedTime() {
        val from = StageGhostPose(0f, 0f, 150f, 100f, 0f)
        val goal = StageGhostPose(500f, 320f, 980f, 790f, 1f)
        val standard = StageGhostMotion(from)
        val high = StageGhostMotion(from)
        repeat(12) { standard.advance(goal, 1f / 60, 280f) }
        repeat(24) { high.advance(goal, 1f / 120, 280f) }
        assertTrue(abs(standard.pose.x - high.pose.x) < .01f)
        assertTrue(abs(standard.pose.height - high.pose.height) < .01f)
    }

    @Test fun aCardTiltsWhileEnteringAndFlattensIntoTheMainWindow() {
        val from = StageGhostPose(0f, 0f, 120f, 180f, 0f, rotationY = 28f)
        val goal = StageGhostPose(300f, 180f, 600f, 400f, 1f)
        val motion = StageGhostMotion(from)
        repeat(60) { motion.advance(goal, 1f / 60f, 280f) }
        assertTrue(abs(motion.pose.rotationY) < .2f)
        assertTrue(StageGhostMotion.settled(motion.pose, goal))
    }

    @Test fun relativeGesturesMaintainOnlyTheMostRecentPendingGroup() {
        val stage = StageSessionState()
        stage.groups = StageTaskGroups.start("Alpha", emptySet()).create("Beta").create("Gamma")
        stage.busy = true
        stage.queueAdjacentGroup(1)
        assertEquals(2, stage.switchRequest?.groupId)
        stage.queueAdjacentGroup(1)
        assertEquals(3, stage.switchRequest?.groupId)
        stage.queueAdjacentGroup(-1)
        assertEquals(2, stage.switchRequest?.groupId)
        assertEquals(1, stage.groups?.activeId)
        stage.clearTransientRequests()
        assertNull(stage.switchRequest)
    }
}
