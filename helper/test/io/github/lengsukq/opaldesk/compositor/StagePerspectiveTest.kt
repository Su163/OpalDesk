package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StagePerspectiveTest {
    @Test fun sideAndHorizontalAnglesMatchreference() {
        assertEquals(28f, StagePerspective.SIDE_YAW_DEGREES, 0f)
        assertEquals(34f, StagePerspective.HORIZONTAL_PITCH_DEGREES, 0f)
        assertEquals(11f / 12f, StagePerspective.SIDE_EDGE_RATIO, .0001f)
        assertEquals(.84f, StagePerspective.HORIZONTAL_EDGE_RATIO, .0001f)
    }

    @Test fun cameraDistanceKeepsTheProjectedEdgeStableAtMaximumYaw() {
        val axis = 500f
        val distance = StagePerspective.cameraDistance(
            axis, StagePerspective.SIDE_YAW_DEGREES,
            StagePerspective.SIDE_YAW_DEGREES, StagePerspective.SIDE_EDGE_RATIO,
        )
        assertTrue(distance > axis)
        val projected = StagePerspective.projectedEdge(
            axis, StagePerspective.SIDE_YAW_DEGREES,
            StagePerspective.SIDE_YAW_DEGREES, StagePerspective.SIDE_EDGE_RATIO,
        )
        assertEquals(axis * kotlin.math.cos(Math.toRadians(28.0)).toFloat() *
            StagePerspective.SIDE_EDGE_RATIO, projected, .05f)
    }

    @Test fun flatStageHasANonZeroFiniteCameraDistance() {
        val flat = StagePerspective.cameraDistance(500f, 0f, 28f, StagePerspective.SIDE_EDGE_RATIO)
        assertTrue(flat.isFinite() && flat > 0f)
    }
}
