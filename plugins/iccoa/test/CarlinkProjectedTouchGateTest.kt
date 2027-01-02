package io.github.lengsukq.opaldesk.extensions.iccoa

import org.junit.Assert.*
import org.junit.Test

class CarlinkProjectedTouchGateTest {
    private val down = CarTouch(0,100,200,-1,-1,0)
    private val up = down.copy(action=1)
    private val move = down.copy(action=2,x=104)
    private var accepting = true
    private val raw = mutableListOf<CarTouch>()
    private val bases = mutableListOf<Pair<Int,Int>>()
    private val forwarded = mutableListOf<CarTouch>()
    private var cancels = 0
    private val gate = CarlinkProjectedTouchGate({ wire ->
        val event = wire.points
        raw.add(event)
        bases.add(wire.sourceWidth to wire.sourceHeight)
        if (accepting) event.copy(x=event.x+20) else null
    }, {forwarded.add(it)}, {cancels++})

    @Test fun calibrationNeverLeaksTailEvenIfItFinishesMidGesture() {
        accepting=false
        gate.apply(CarlinkWireTouch(down,1920,888))
        accepting=true
        gate.apply(CarlinkWireTouch(up,1920,888))
        assertEquals(listOf(down,up),raw)
        assertTrue(forwarded.isEmpty()); assertEquals(0,cancels)
        gate.apply(CarlinkWireTouch(down,1920,888)); gate.apply(CarlinkWireTouch(up,1920,888))
        assertEquals(listOf(down.copy(x=120),up.copy(x=120)),forwarded)
    }

    @Test fun rawOutOfDeclaredRangeAndStableBasisReachCalibrationUnchanged() {
        accepting=false
        val down = CarlinkWireTouch(down.copy(x=2253,y=1006),1920,888)
        gate.apply(down); gate.apply(down.copy(points=down.points.copy(action=1)))
        assertEquals(listOf(2253,2253),raw.map { it.x })
        assertEquals(listOf(1006,1006),raw.map { it.y })
        assertEquals(listOf(1920 to 888,1920 to 888),bases)
        assertTrue(forwarded.isEmpty())
    }

    @Test fun mappingFailureCancelsPriorDownWithoutSynthesizingClick() {
        gate.apply(CarlinkWireTouch(down,1920,888))
        accepting=false; gate.apply(CarlinkWireTouch(move,1920,888))
        accepting=true; gate.apply(CarlinkWireTouch(up,1920,888))
        assertEquals(listOf(down.copy(x=120)),forwarded)
        assertEquals(1,cancels)
    }

    @Test fun resetAlsoCancelsCalibrationCollectorAndNeverSendsUp() {
        accepting=false; gate.apply(CarlinkWireTouch(down,1920,888)); gate.cancel(); gate.cancel()
        assertEquals(listOf(down,down.copy(action=3)),raw)
        assertTrue(forwarded.isEmpty()); assertEquals(0,cancels)
    }
}
