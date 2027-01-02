package io.github.lengsukq.opaldesk.plugins

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class CarRawTouchCalibrationTest {
    private val g = CarGeometry(2560,1184,30,160)
    private val id = "b".repeat(64)
    private val values = mutableMapOf<String,CarTouchFit>()
    private val store = object:CarTouchStore {
        override fun read(key:String) = values[key]
        override fun write(key:String,fit:CarTouchFit?) {
            if (fit == null) values.remove(key) else values[key]=fit
        }
    }
    private val c = CarTouchController()
    private fun open(mode:CarTouchBasisMode=CarTouchBasisMode.AUTO, token:String=id):Long =
        c.ticket().also { owner ->
            assertTrue(c.open(owner,store,g,token,12,-8,true,mode){true})
            c.rendered(owner,true,160)
        }
    private fun point(target:CarPoint,encoded:Boolean):Pair<Int,Int> =
        ((if(encoded)2559 else 1919)*target.x).roundToInt() to
            ((if(encoded)1183 else 887)*target.y).roundToInt()
    private fun tap(owner:Long,p:Pair<Int,Int>,w:Int=1920,h:Int=888):List<IntArray> =
        listOf(0,1).map { c.routeRaw(owner,it,p.first,p.second,-1,-1,w,h) }
    private fun calibrate(owner:Long,encoded:Boolean,badFifth:Boolean=false) {
        c.start(owner)
        (CarTouchFit.targets + CarTouchFit.check).forEachIndexed { idx,p ->
            c.presented(owner,idx)
            val (x,y)=point(p,encoded)
            val pair=if(idx==4&&badFifth) x-120 to y else x to y
            assertTrue(tap(owner,pair).all{it.isEmpty()})
        }
    }
    private fun assertAt(target:CarPoint,edges:List<IntArray>) {
        val (x,y)=g.pixels(target)
        assertEquals(4,edges[0].size)
        assertArrayEquals(edges[0],edges[1])
        assertTrue(abs(x-edges[0][0])<=2)
        assertTrue(abs(y-edges[0][1])<=2)
    }
    @Test fun reportedPixelCoordinatesSaveAndSurviveReconnect() {
        val owner=open();calibrate(owner,false)
        assertEquals(CarCalibrationResult.SAVED,c.status.value.result)
        assertTrue(c.status.value.awaitingResult)
        val p=CarPoint(.80,.72)
        assertTrue(tap(owner,point(p,false)).all{it.isEmpty()})
        c.dismissResult(owner); assertAt(p,tap(owner,point(p,false)))
        c.end(owner); val next=open();assertAt(p,tap(next,point(p,false)));assertTrue(c.status.value.calibrated)
    }
    @Test fun encodedCoordinatesDespiteSmallerReportSaveWithoutPreclipping() {
        val owner=open();calibrate(owner,true)
        assertEquals(CarCalibrationResult.SAVED,c.status.value.result)
        c.dismissResult(owner)
        listOf(CarPoint(.01,.01),CarPoint(.79,.82),CarPoint(.95,.96)).forEach { p -> assertAt(p,tap(owner,point(p,true))) }
    }
    @Test fun fifthPointFailureKeepsOldFitAndRequiresExplicitExitOrRetry() {
        val owner=open();calibrate(owner,true);c.dismissResult(owner)
        val before=values.toMap()
        calibrate(owner,true,badFifth=true)
        assertEquals(CarCalibrationReason.VERIFICATION,c.status.value.reason)
        assertEquals(CarCalibrationResult.RETRY,c.status.value.result)
        assertEquals(before,values)
        assertTrue(c.status.value.awaitingResult)
        val p=CarPoint(.84,.71)
        assertTrue(tap(owner,point(p,true)).all{it.isEmpty()})
        c.dismissResult(owner);assertAt(p,tap(owner,point(p,true)))
        calibrate(owner,true)
        assertEquals(CarCalibrationResult.SAVED,c.status.value.result)
    }
    @Test fun reportedAndVideoManualModesAreDeterministicAndIsolated() {
        val old=open();calibrate(old,false);c.dismissResult(old);c.end(old)
        val declared=open(CarTouchBasisMode.DECLARED)
        assertArrayEquals(intArrayOf(1292,784,-1,-1),tap(declared,960 to 594)[0])
        c.end(declared)
        val video=open(CarTouchBasisMode.VIDEO)
        assertArrayEquals(intArrayOf(972,586,-1,-1),tap(video,960 to 594)[0])
        assertFalse(c.status.value.calibrated)
    }
    @Test fun basisChangesAbortCalibrationAndMissingOrOutOfRangeNeverInject() {
        val owner=open();c.start(owner);c.presented(owner,0)
        assertTrue(tap(owner,point(CarTouchFit.targets[0],false)).all {it.isEmpty()})
        c.presented(owner,1)
        assertTrue(tap(owner,point(CarTouchFit.targets[1],false),1280,720).all {it.isEmpty()})
        assertEquals(CarCalibrationReason.BASIS_CHANGED,c.status.value.reason)
        c.dismissResult(owner)
        assertTrue(c.routeRaw(owner,0,8191,5,-1,-1,1920,888).isEmpty())
        assertTrue(c.routeRaw(owner,1,8191,5,-1,-1,1920,888).isEmpty())
        assertTrue(c.routeRaw(owner,0,10,10,15,-1,1920,888).isEmpty())
        assertTrue(c.routeRaw(owner,0,10,10,-1,-1,9000,888).isEmpty())
    }
    @Test fun transientIdentityAndDifferentBasisCannotReuseSavedFit() {
        val owner=open(token="");calibrate(owner,true);c.dismissResult(owner)
        assertTrue(values.isEmpty());c.end(owner)
        val next=open();calibrate(next,true);c.dismissResult(next);c.end(next)
        val diff=open();tap(diff,500 to 300,1280,720)
        assertFalse(c.status.value.calibrated)
        assertEquals(1,values.size)
    }
    @Test fun legacyFitRetainedButNotAppliedToAnUnknownRawBasisAndOverflowCannotClickEdge() {
        val legacy=c.ticket()
        c.open(legacy,store,g,id,0,0){true}
        c.rendered(legacy,true,160);c.start(legacy)
        (CarTouchFit.targets+CarTouchFit.check).forEachIndexed { i,p ->
            c.presented(legacy,i)
            val (x,y)=g.pixels(CarPoint(p.x*.8+.1,p.y*.8+.1))
            c.route(legacy,0,x,y,-1,-1);c.route(legacy,1,x,y,-1,-1)
        }
        val previous = values.toMap()
        c.end(legacy)
        val owner=open()
        assertTrue(c.status.value.legacyCalibrationStored)
        assertFalse(c.status.value.calibrated)
        assertArrayEquals(intArrayOf(1292,584,-1,-1),tap(owner,960 to 444)[0])
        assertTrue(tap(owner,2420 to 1040).all { it.isEmpty() })
        c.end(owner)
        val manual=open(CarTouchBasisMode.VIDEO)
        assertArrayEquals(intArrayOf(2432,1032,-1,-1),tap(manual,2420 to 1040)[0])
        assertEquals(previous,values)
    }

    @Test fun rawDiagnosticsUseSeparateRateGateAndNeverAcceptCoordinates() {
        val d=CarInputDiagnosticGate()
        val raw="iccoa_raw n8 rx1 ry2 vx0 vy0 clip2 short2 moved1"
        assertTrue(d.accept(raw,0));assertFalse(d.accept(raw,4999));assertTrue(d.accept(raw,5000))
        assertFalse(d.accept("$raw x=20",10000))
        assertTrue(d.accept("iccoa_input d4 u4 m0 c0 bad0 coal0 drop0 wait1 ms1",0))
    }
}
