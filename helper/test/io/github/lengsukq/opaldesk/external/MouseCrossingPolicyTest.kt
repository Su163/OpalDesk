package io.github.lengsukq.opaldesk.external

import org.junit.Assert.*
import org.junit.Test

class MouseCrossingPolicyTest {
    @Test fun externalAlwaysUsesOppositeEdgeEvenInPortrait() {
        assertEquals(MonitorSide.LEFT, MonitorSide.RIGHT.facing(false))
        assertEquals(MonitorSide.RIGHT, MonitorSide.LEFT.facing(false))
        assertEquals(MonitorSide.BELOW, MonitorSide.ABOVE.facing(false))
        assertEquals(MonitorSide.ABOVE, MonitorSide.BELOW.facing(false))
    }

    @Test fun crossesSamePhysicalSeamBothWaysOnDifferentResolutionScreens() {
        for (side in MonitorSide.entries) {
            val policy = MouseCrossingPolicy(side)
            for (local in listOf(true, false)) {
                val w = if (local) 1440 else 1920
                val h = if (local) 3200 else 1080
                val t = if (local) 10L else 1000L
                val edge = side.facing(local)
                val x = when (edge) { MonitorSide.LEFT -> 0f; MonitorSide.RIGHT -> w - 1f; else -> w * .5f }
                val y = when (edge) { MonitorSide.ABOVE -> 0f; MonitorSide.BELOW -> h - 1f; else -> h * .5f }
                assertFalse(policy.hover(local, w, h, x, y, t))
                assertFalse(policy.hover(local, w, h, w / 2f, h / 2f, t + 5))
                assertTrue(policy.hover(local, w, h, x, y, t + 20))
                assertFalse(policy.commit(t + 179))
                assertTrue(policy.commit(t + 180))
                assertFalse(policy.commit(t + 181))
            }
        }
    }

    private val policy = MouseCrossingPolicy(MonitorSide.RIGHT)
    private fun move(x: Float, time: Long, y: Float = 400f) = policy.hover(true, 1000, 800, x, y, time)

    @Test fun landingOnEdgeDoesNotBounceAndNeedsFreshInteriorApproach() {
        assertFalse(move(400f, 1))
        assertTrue(move(999f, 10))
        assertTrue(policy.commit(170))
        assertFalse(move(400f, 190))
        assertFalse(move(999f, 230))
        assertFalse(move(999f, 540))
        assertFalse(move(987f, 550))
        assertFalse(move(999f, 560))
        assertFalse(move(960f, 570))
        assertTrue(move(999f, 580))
    }

    @Test fun movingAwaySlidingClickAndSlowCallbackCancel() {
        move(400f, 1)
        assertTrue(move(999f, 10))
        assertFalse(move(990f, 20))
        assertFalse(policy.commit(170))
        move(540f, 200)
        assertTrue(move(999f, 220))
        assertFalse(move(999f, 225, 415f))
        assertFalse(policy.commit(380))
        move(460f, 400)
        assertTrue(move(999f, 410))
        policy.cancel()
        assertFalse(policy.commit(570))
        move(510f, 600)
        assertTrue(move(999f, 610))
        assertFalse(policy.commit(1110))
    }

    @Test fun rejectsCornersWrongEdgeOldHoverAndOutOfBounds() {
        move(600f, 10)
        assertFalse(move(0f, 20))
        assertFalse(move(999f, 30, 1f))
        assertFalse(move(999f, 40, 799f))
        move(600f, 100)
        assertFalse(move(999f, 450))
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f, 1000f)) {
            move(600f, 500)
            assertFalse(move(bad, 510))
            assertFalse(move(999f, 520))
        }
    }

    @Test fun updatedDisplayDimensionsReplaceTheOldSeamInTheSameSession() {
        val p = MouseCrossingPolicy(MonitorSide.RIGHT)
        fun approach(height: Int, y: Float, now: Long): Boolean {
            p.hover(true, 1000, height, 500f, y, now, 1000, 600)
            return p.hover(true, 1000, height, 999f, y, now + 10, 1000, 600)
        }
        assertTrue(approach(800, 160f, 10))
        p.cancel()
        // Same display ID now reports 1200px high; center-aligned seam is [300, 900).
        assertFalse(approach(1200, 160f, 30))
        assertTrue(approach(1200, 360f, 50))
        assertTrue(p.commit(220))
    }

    @Test fun maximallyStaggeredMonitorsAllowBothDirectionsWithoutAccidentalCorners() {
        val p = MouseCrossingPolicy(MonitorSide.RIGHT, DisplayPairLayout(MonitorSide.RIGHT, offsetPx = 9999))
        fun armAndHover(local: Boolean, y: Float, t: Long): Boolean {
            val edge = if (local) 999f else 0f
            p.hover(local, 1000, 800, 500f, y, t, 1000, 800)
            return p.hover(local, 1000, 800, edge, y, t + 10, 1000, 800)
        }
        assertFalse(armAndHover(true, 755f, 0))
        assertTrue(armAndHover(true, 765f, 20))
        assertTrue(p.commit(190))
        assertEquals(1f to 13f, p.lastTargetPoint)
        assertFalse(armAndHover(false, 47f, 600))
        assertTrue(armAndHover(false, 34f, 620))
        assertTrue(p.commit(790))
        assertEquals(998f to 786f, p.lastTargetPoint)
    }

    @Test fun staggeredSeamRejectsNonOverlappingRegionAndMapsTargetPoint() {
        val staggered = DisplayPairLayout(MonitorSide.RIGHT, PairAlignment.CENTER, offsetPx = 400)
        val p = MouseCrossingPolicy(MonitorSide.RIGHT, staggered)
        // Host 1000x800, external 1000x800 shifted down 400px -> shared seam is y in [400, 800) on host.
        assertFalse(p.hover(true, 1000, 800, 500f, 200f, 10L, 1000, 800))
        assertFalse(p.hover(true, 1000, 800, 999f, 200f, 20L, 1000, 800))
        assertFalse(p.hover(true, 1000, 800, 500f, 600f, 30L, 1000, 800))
        assertTrue(p.hover(true, 1000, 800, 999f, 600f, 40L, 1000, 800))
        assertTrue(p.commit(200L))
        assertEquals(1f to 200f, p.lastTargetPoint)
    }
}
