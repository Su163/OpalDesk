package io.github.lengsukq.opaldesk.plugins

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs


class CarTouchCalibrationTest {
    private val g = CarGeometry(2560,1184,30,175)
    private val identity = "a".repeat(64)
    private val memory = object : CarTouchStore {
        private val table = mutableMapOf<String,CarTouchFit>()
        override fun read(key:String) = table[key]
        override fun write(key:String,fit:CarTouchFit?) { if (fit == null) table.remove(key) else table[key]=fit }
    }
    private val input = CarTouchController()
    private fun open(token:String=identity, geometry:CarGeometry=g):Long = input.ticket().also { owner ->
        assertTrue(input.open(owner,memory,geometry,token,12,-8) { true })
        input.rendered(owner,true,175)
    }
    private fun raw(p:CarPoint):Pair<Int,Int> = g.pixels(CarPoint(.1 + p.y*.8,.08 + (1-p.x)*.82))
    private fun tap(owner:Long, p:Pair<Int,Int>) {
        assertEquals(0,input.route(owner,0,p.first,p.second,-1,-1).size)
        assertEquals(0,input.route(owner,1,p.first,p.second,-1,-1).size)
    }
    private fun corners(owner:Long) {
        input.start(owner)
        CarTouchFit.targets.forEachIndexed { i,p ->
            assertEquals(i,input.status.value.step)
            input.presented(owner,i)
            tap(owner,raw(p))
        }
        assertEquals(4,input.status.value.step)
    }
    private fun calibrate(owner:Long) {
        corners(owner); input.presented(owner,4)
        tap(owner,raw(CarTouchFit.check))
        assertEquals(CarCalibrationResult.SAVED,input.status.value.result)
    }
    @Test fun allFiveTapsSwallowedRealRouteBothContactsCorrectedExactlyOnce() {
        val owner=open()
        calibrate(owner)
        val a=CarPoint(.2,.7); val b=CarPoint(.76,.12)
        val p=raw(a); val q=raw(b); val ea=g.pixels(a); val eb=g.pixels(b)
        val result=input.route(owner,261,p.first,p.second,q.first,q.second)
        listOf(ea.first,ea.second,eb.first,eb.second).forEachIndexed { i,v -> assertTrue(abs(result[i]-v)<=2) }
        assertNotNull(memory.read(carTouchStorageKey(identity,g)!!))
    }
    @Test fun capturedCalibrationNeverTransfersToChildOrDifferentCarOrResolution() {
        val first=open(); calibrate(first); input.end(first)
        assertFalse(input.status.value.calibrated)
        val second=open("b".repeat(64))
        assertFalse(input.status.value.calibrated)
        val third=open(geometry=g.copy(width=1280,height=592)); assertFalse(input.status.value.calibrated)
        assertTrue(input.route(first,0,10,10,-1,-1).isEmpty())
        assertTrue(input.route(second,0,10,10,-1,-1).isEmpty())
        val last=open(); assertTrue(input.status.value.calibrated)
        input.end(third); assertEquals(last,input.status.value.owner)
    }
    @Test fun fifthMismatchPreservesPreviousFitAndCannotAccidentallyClick() {
        val owner=open(); calibrate(owner); val key=carTouchStorageKey(identity,g)!!
        val previous=memory.read(key)
        corners(owner);input.presented(owner,4);tap(owner,5 to 5)
        assertEquals(CarCalibrationResult.RETRY,input.status.value.result)
        assertEquals(previous,memory.read(key))
        assertTrue(input.status.value.calibrated)
    }
    @Test fun unknownIdentityNeverPersistsAndOffsetsFallbackOnlyOnce() {
        listOf("","sample name","01:22:33:44:55:66", "A".repeat(64)).forEach { assertNull(carTouchStorageKey(it,g)) }
        val owner=open("");assertFalse(input.status.value.persistent)
        assertArrayEquals(intArrayOf(112,92,-1,-1),input.route(owner,0,100,100,-1,-1))
        assertArrayEquals(intArrayOf(2559,0,62,0),input.route(owner,261,2558,0,50,8))
        calibrate(owner); input.end(owner); open(""); assertFalse(input.status.value.calibrated)
    }
    @Test fun resetRestoresManualOffsetsAndDeletesOnlyThisProfile() {
        val a=open(); calibrate(a)
        val b=open("b".repeat(64));calibrate(b);input.reset(b)
        assertNull(memory.read(carTouchStorageKey("b".repeat(64),g)!!))
        assertNotNull(memory.read(carTouchStorageKey(identity,g)!!))
        assertArrayEquals(intArrayOf(62,42,-1,-1),input.route(b,0,50,50,-1,-1))
    }
    @Test fun onlyTapOnPresentedTargetCountsAndOneTouchUpNeverLeaks() {
        val owner=open();input.start(owner)
        tap(owner,raw(CarTouchFit.targets[0]));assertEquals(0,input.status.value.step)
        input.presented(owner,0)
        val (x,y)=raw(CarTouchFit.targets[0])
        assertTrue(input.route(owner,0,x,y,-1,-1).isEmpty())
        assertTrue(input.route(owner,261,x,y,x+20,y+20).isEmpty())
        assertTrue(input.route(owner,1,x,y,-1,-1).isEmpty())
        assertEquals(0,input.status.value.step)
        assertTrue(input.route(owner,0,x,y,-1,-1).isEmpty())
        assertTrue(input.route(owner,2,x+150,y,-1,-1).isEmpty())
        assertTrue(input.route(owner,1,x,y,-1,-1).isEmpty())
        assertEquals(0,input.status.value.step)
        tap(owner,x to y); assertEquals(1,input.status.value.step)
        tap(owner,x to y); assertEquals(1,input.status.value.step)
    }
    @Test fun cancelDetachAndStaleCloseAreFailSafe() {
        val owner=open();input.start(owner);input.rendered(owner,false)
        assertEquals(CarCalibrationResult.CANCELLED,input.status.value.result)
        input.start(owner);assertEquals(-1,input.status.value.step)
        input.end(owner)
        assertTrue(input.route(owner,1,25,30,-1,-1).isEmpty())
        val next=open();assertFalse(input.open(owner,memory,g,identity,0,0) { true })
        input.end(owner); assertEquals(next,input.status.value.owner)
        assertFalse(input.open(input.ticket(),memory,g,identity,0,0){false})
    }
    @Test fun malformedAndDegenerateSamplesRejected() {
        val owner=open()
        assertTrue(input.route(owner,0,0,0,20,-1).isEmpty())
        input.start(owner)
        repeat(4) { i -> input.presented(owner,i);tap(owner,100 to 100) }
        assertEquals(CarCalibrationResult.RETRY,input.status.value.result)
        listOf("NaN,0,0,0,1,0","1,2,3,2,4,1","1,2","Infinity,0,0,0,1,0").forEach {
            assertNull(CarTouchFit.deserialize(it))
        }
    }
    @Test fun diagnosticRejectsIdentityCoordinatesAndRatesLimits() {
        val d=CarInputDiagnosticGate();val sample="iccoa_input d3 u3 m222 c0 bad1 coal2 drop0 wait19 ms23"
        assertFalse(d.accept("$sample x=350 y=490",0));assertFalse(d.accept("$sample $identity",0))
        val basis="iccoa_basis sw1920 sh720 vw2560 vh1184"
        assertTrue(d.accept(basis,0)); assertFalse(d.accept(basis,8000))
        assertTrue(d.accept("iccoa_basis sw0 sh300 vw2560 vh1184",0))
        assertTrue(d.accept("iccoa_basis sw1600 sh0 vw2560 vh1184",0))
        assertTrue(d.accept("iccoa_basis sw0 sh0 vw2560 vh1184",0))
        assertFalse(d.accept("iccoa_basis sw20 sh30 vw2560 vh1184",10000))
        assertFalse(d.accept("iccoa_basis sw0 sh0 vw0 vh1184",10000))
        assertTrue(d.accept(sample,0));assertFalse(d.accept(sample,4999));assertTrue(d.accept(sample,5000))
        assertFalse(d.accept(sample.replace("222","9999999"),11000))
    }
}
