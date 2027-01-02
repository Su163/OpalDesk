package io.github.lengsukq.opaldesk.extensions.iccoa

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CarlinkWireTouchTest {
    private val video = IccoaVideoConfig("127.0.0.1",2560,1184)
    private fun next(seq: CarlinkTouchSequence, fields: String) = seq.nextRaw(JSONObject(fields),video)

    @Test fun H5BothUnitsRemainUnclippedBeforeHostMapping() {
        for ((x,y) in listOf(1700 to 780, 2253 to 1006)) {
            val seq = CarlinkTouchSequence()
            val down = next(seq,"""{"action":0,"width":1920,"height":888,"x0":$x,"y0":$y}""")!!
            assertEquals(CarTouch(0,x,y,-1,-1,0),down.points)
            assertEquals(1920,down.sourceWidth); assertEquals(888,down.sourceHeight)
            val up = next(seq,"""{"action":1,"count":0}""")!!
            assertEquals(down.copy(points=down.points.copy(action=1)),up)
            if (x>=1920) assertEquals(2559,down.toVideo(video).x)
        }
    }

    @Test fun omittedBasisInheritsAcrossOneGestureSoUpCannotJump() {
        val seq = CarlinkTouchSequence()
        val down = next(seq,"""{"action":0,"width":1920,"height":888,"x0":960,"y0":444}""")!!
        val up = next(seq,"""{"action":1,"x0":960,"y0":444}""")!!
        assertEquals(down.copy(points=down.points.copy(action=1)),up)
        assertEquals(1280,up.toVideo(video).x); assertEquals(592,up.toVideo(video).y)
        val fresh = next(seq,"""{"action":0,"x0":960,"y0":444}""")!!
        assertEquals(0,fresh.sourceWidth); assertEquals(960,fresh.toVideo(video).x)
    }

    @Test fun clearedReleaseIgnoresUnusedCoordinatesAndKeepsPriorBasis() {
        val seq = CarlinkTouchSequence()
        val down = next(seq,"""{"action":0,"width":1920,"height":888,"x0":2100,"y0":950}""")!!
        val up = next(seq,"""{"action":1,"count":0,"width":-1,"height":-1,"x0":-1,"y0":-1}""")!!
        assertEquals(down.copy(points=down.points.copy(action=1)),up)
        assertNull(next(seq,"""{"action":1,"count":0}"""))
    }

    @Test fun changedExplicitBasisCancelsAndRejectsOrphanRelease() {
        val seq = CarlinkTouchSequence()
        next(seq,"""{"action":0,"width":1920,"height":888,"x0":960,"y0":444}""")!!
        assertNull(next(seq,"""{"action":2,"width":2560,"height":1184,"x0":1280,"y0":592}"""))
        assertNull(next(seq,"""{"action":1,"count":0}"""))
        assertNotNull(next(seq,"""{"action":0,"width":2560,"height":1184,"x0":1280,"y0":592}"""))
    }

    @Test fun malformedAndOverflowCoordinatesNeverCreateOriginTaps() {
        for (fields in listOf("\"x0\":-2,\"y0\":10","\"x0\":8192,\"y0\":10","\"x0\":1e300,\"y0\":10",
            "\"x0\":1,\"y0\":\"NaN\"","\"x0\":1,\"y0\":2,\"width\":\"bad\"",
            "\"x0\":1,\"y0\":2,\"height\":99999")) {
            assertNull(next(CarlinkTouchSequence(),"{\"action\":0,$fields}"))
        }
    }

    @Test fun diagnosticsExposeCountsOnlyNotRawCoordinates() {
        val d = CarlinkRawDiagnostics()
        val first = CarlinkWireTouch(CarTouch(0,2200,1000,-1,-1,0),1920,888)
        d.accept(first,video,0)
        d.accept(first.copy(points=first.points.copy(action=1,x=2230)),video,80_000_000)
        assertEquals("iccoa_raw n2 rx2 ry2 vx0 vy0 clip2 short1 moved1",d.summary())
        assertNull(d.summary())
        d.accept(first,video,100_000_000)
        d.cancelGesture()
        d.accept(first.copy(points=first.points.copy(action=1)),video,200_000_000)
        assertEquals("iccoa_raw n4 rx4 ry4 vx0 vy0 clip4 short1 moved1",d.summary())
    }
}
