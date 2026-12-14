package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.*
import org.junit.Test

class StageSwitchMotionPolicyTest {
    @Test fun noSnapshotReadsWhenMotionIsDisabledOrUnderMemoryPressure() {
        assertFalse(StageSwitchMotionPolicy.enabled(0, 1f))
        assertFalse(StageSwitchMotionPolicy.enabled(100, 0f))
        assertTrue(StageSwitchMotionPolicy.enabled(100, .5f))
        assertEquals(0L, StageSwitchMotionPolicy.captureBudgetMs(false, 0))
        assertEquals(0L, StageSwitchMotionPolicy.captureBudgetMs(true, 2))
        assertTrue(StageSwitchMotionPolicy.captureBudgetMs(true, 0) in 1L..50L)
    }

    @Test fun parkedAndStaleFramesCannotFinishTheHandoff() {
        assertFalse(StageSwitchMotionPolicy.readyForHandoff(true, true, true, true))
        assertFalse(StageSwitchMotionPolicy.readyForHandoff(false, false, true, true))
        assertFalse(StageSwitchMotionPolicy.readyForHandoff(false, true, false, true))
        assertFalse(StageSwitchMotionPolicy.readyForHandoff(false, true, true, false))
        assertTrue(StageSwitchMotionPolicy.readyForHandoff(false, true, true, true))
    }
}
