package io.github.lengsukq.opaldesk.extensions.iccoa

import org.junit.Assert.*
import org.junit.Test

class CarlinkProjectedTouchGateTest {
    private val down = CarTouch(0,100,200,-1,-1,0)
    private val up = down.copy(action=1)
    private val move = down.copy(action=2,x=104)
    private var accepting = true
    private val raw = mutableListOf<CarTouch>()
    private val forwarded = mutableListOf<CarTouch>()
    private var cancels = 0
    private val gate = CarlinkProjectedTouchGate({ event ->
        raw.add(event)
        if (accepting) event.copy(x=event.x+20) else null
    }, {forwarded.add(it)}, {cancels++})

    @Test fun calibrationNeverLeaksTailEvenIfItFinishesMidGesture() {
        accepting=false
        gate.apply(down)
        accepting=true
        gate.apply(up)
        assertEquals(listOf(down,up),raw)
        assertTrue(forwarded.isEmpty()); assertEquals(0,cancels)
        gate.apply(down); gate.apply(up)
        assertEquals(listOf(down.copy(x=120),up.copy(x=120)),forwarded)
    }

    @Test fun mappingFailureCancelsPriorDownWithoutSynthesizingClick() {
        gate.apply(down)
        accepting=false; gate.apply(move)
        accepting=true; gate.apply(up)
        assertEquals(listOf(down.copy(x=120)),forwarded)
        assertEquals(1,cancels)
    }

    @Test fun resetAlsoCancelsCalibrationCollectorAndNeverSendsUp() {
        accepting=false; gate.apply(down); gate.cancel(); gate.cancel()
        assertEquals(listOf(down,down.copy(action=3)),raw)
        assertTrue(forwarded.isEmpty()); assertEquals(0,cancels)
    }
}
