package io.github.lengsukq.opaldesk.plugins

import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class CarTouchStatus(val owner: Long = 0, val geometry: CarGeometry? = null,
    val attached: Boolean = false, val actualDpi: Int = 0, val calibrated: Boolean = false,
    val persistent: Boolean = false, val step: Int = -1, val result: CarCalibrationResult = CarCalibrationResult.NONE,
    val awaitingResult: Boolean = false, val reason: CarCalibrationReason = CarCalibrationReason.NONE,
    val sourceWidth: Int = 0, val sourceHeight: Int = 0, val mode: CarTouchBasisMode = CarTouchBasisMode.AUTO,
    val legacyCalibrationStored: Boolean = false)

/** One authenticated helper connection owns receiver input. Ordinary phone/mouse input never enters here. */
internal object CarTouchSession : CarTouchController({ OpalLogStore.i("ProjectionInput",it) })

internal open class CarTouchController(private val diagnostic:(String)->Unit = {}) {
    private val mutableStatus = MutableStateFlow(CarTouchStatus())
    val status = mutableStatus.asStateFlow()
    private var epoch = 0L
    private var ticket = 0L
    private var store: CarTouchStore? = null
    private var entry: String? = null
    private var matrix: CarTouchFit? = null
    private var rawBasis: CarRawTouchBasis? = null
    private var rawMatrix: CarTouchFit? = null
    private var rawEnabled = false
    private var rawGesture = false
    private val basisDiagnostics = mutableSetOf<CarRawTouchBasis>()
    private var mode = CarTouchBasisMode.AUTO
    private var capture: CarTouchRun? = null
    private var captureBasis: CarRawTouchBasis? = null
    private var presentedStep = -1
    private var dx = 0
    private var dy = 0
    private val consumed = IntArray(0)

    @Synchronized fun ticket() = ++epoch
    @Synchronized fun open(owner: Long, storage: CarTouchStore, g: CarGeometry, token: String,
                           offsetX: Int, offsetY: Int, rawAvailable: Boolean = false,
                           mode: CarTouchBasisMode = CarTouchBasisMode.AUTO, current: ()->Boolean): Boolean {
        if (!current() || owner < ticket) return false
        ticket = owner
        store = storage
        entry = carTouchStorageKey(token,g)
        matrix = entry?.let(storage::read)
        rawBasis = null; rawMatrix = null; rawGesture = false
        basisDiagnostics.clear()
        rawEnabled = rawAvailable; this.mode = mode
        clearCapture()
        dx = offsetX.coerceIn(-100,100); dy = offsetY.coerceIn(-100,100)
        mutableStatus.value = CarTouchStatus(owner,g,calibrated=usesLegacyFit(),persistent=entry != null,mode=mode,
            legacyCalibrationStored=rawEnabled && matrix != null)
        diagnostic("car_output ${g.width}x${g.height}@${g.fps} dpi=${g.dpi} calibrated=${usesLegacyFit()}")
        return true
    }
    @Synchronized fun end(owner: Long) {
        if (status.value.owner != owner) return
        clearCapture(); matrix = null; store = null; entry = null
        rawBasis = null; rawMatrix = null; rawGesture = false; rawEnabled = false
        mutableStatus.value = CarTouchStatus()
    }
    @Synchronized fun rendered(owner: Long, attached: Boolean, actualDpi: Int = 0) {
        val s = status.value
        if (s.owner != owner || owner == 0L) return
        if (!attached) {
            if (s.step >= 0) stop(owner)
            dismissResult(owner)
        }
        mutableStatus.value = status.value.copy(attached=attached,actualDpi=if(attached) actualDpi else 0)
    }
    @Synchronized fun start(owner: Long) {
        val s = status.value
        if (s.owner != owner || !s.attached || s.step >= 0 || s.geometry == null) return
        clearCapture()
        mutableStatus.value = s.copy(step=0,result=CarCalibrationResult.NONE,awaitingResult=false,reason=CarCalibrationReason.NONE)
    }
    @Synchronized fun presented(owner: Long, step: Int) {
        if (status.value.owner == owner && status.value.step == step) presentedStep = step
    }
    @Synchronized fun stop(owner: Long) {
        val s = status.value
        if (s.owner != owner || s.step < 0) return
        clearCapture()
        mutableStatus.value = s.copy(step=-1,result=CarCalibrationResult.CANCELLED,awaitingResult=false)
    }
    @Synchronized fun dismissResult(owner: Long) {
        val s = status.value
        if (s.owner == owner && s.awaitingResult) mutableStatus.value = s.copy(awaitingResult=false)
    }
    @Synchronized fun reset(owner: Long) {
        val s = status.value
        if (s.owner != owner || s.step >= 0) return
        rawBasis?.key(entry,mode)?.let { store?.write(it,null) }
        rawMatrix = null
        if (!rawEnabled) {
            entry?.let { store?.write(it,null) }
            matrix = null
        }
        mutableStatus.value = s.copy(calibrated=false,result=CarCalibrationResult.NONE,awaitingResult=false,reason=CarCalibrationReason.NONE)
    }

    @Synchronized fun route(owner: Long, action: Int, x: Int, y: Int, x2: Int, y2: Int): IntArray {
        val s = status.value
        val g = s.geometry ?: return consumed
        if (s.owner != owner) return consumed
        if (captureIfNeeded(g,null,action,x,y,x2,y2)) return consumed
        if (!g.accepts(x,y) || !validSecond(x2,y2,g)) return consumed
        return transform(x,y,x2,y2) { px,py -> applyLegacy(g,px,py,matrix) }
    }

    @Synchronized fun routeRaw(owner: Long, action: Int, x: Int, y: Int, x2: Int, y2: Int,
                               sourceWidth: Int, sourceHeight: Int): IntArray {
        val s = status.value
        val g = s.geometry ?: return consumed
        if (s.owner != owner || !rawEnabled) return consumed
        val basis = CarRawTouchBasis.create(sourceWidth,sourceHeight,g) ?: return consumed
        val kind = action and 255
        if (kind == 0) {
            if (rawBasis != basis && s.step >= 0 && capture != null) {
                complete(CarCalibrationResult.RETRY,CarCalibrationReason.BASIS_CHANGED,-1)
                return consumed
            }
            if (rawBasis != basis) selectRawBasis(basis)
            rawGesture = true
        } else if (!rawGesture || rawBasis != basis) return consumed
        if (kind == 1 || kind == 3) rawGesture = false
        if (captureIfNeeded(g,basis,action,x,y,x2,y2)) return consumed
        if (!basis.accepts(x,y) || !validSecond(x2,y2,basis.reference)) return consumed
        if (rawMatrix == null && (!basis.acceptsUnverified(x,y,mode) ||
                (x2 >= 0 && !basis.acceptsUnverified(x2,y2,mode)))) return consumed
        return transform(x,y,x2,y2) { px,py ->
            val raw = rawMatrix
            if (raw != null) g.pixels(raw.apply(basis.reference.normalized(px,py)))
            else {
                val (mappedX,mappedY) = basis.mapUnverified(px,py,mode)
                applyLegacy(g,mappedX,mappedY,null)
            }
        }
    }

    private fun selectRawBasis(basis: CarRawTouchBasis) {
        rawBasis = basis
        rawMatrix = basis.key(entry,mode)?.let { store?.read(it) }
        mutableStatus.value = status.value.copy(calibrated=rawMatrix != null || usesLegacyFit(),
            sourceWidth=basis.declaredWidth,sourceHeight=basis.declaredHeight)
        if (basisDiagnostics.size < 4 && basisDiagnostics.add(basis))
            diagnostic("car_raw_basis sw${basis.declaredWidth} sh${basis.declaredHeight} mode=${mode.setting} calibrated=${rawMatrix != null}")
    }

    private fun captureIfNeeded(g: CarGeometry,basis: CarRawTouchBasis?,action: Int,x: Int,y: Int,x2: Int,y2: Int): Boolean {
        val s = status.value
        if (s.awaitingResult) return true
        if (s.step < 0) return false
        if (!s.attached || presentedStep != s.step) return true
        if (capture == null) {
            if (action and 255 != 0) return true
            capture = CarTouchRun(g,basis?.reference ?: g)
            captureBasis = basis
        }
        if (captureBasis != basis) {
            complete(CarCalibrationResult.RETRY,CarCalibrationReason.BASIS_CHANGED,-1)
            return true
        }
        val run = checkNotNull(capture)
        val result = run.event(action,x,y,x2 != -1 || y2 != -1)
        if (result == CarCalibrationResult.NONE) {
            if (s.step != run.step) { presentedStep = -1; mutableStatus.value = s.copy(step=run.step) }
            return true
        }
        if (result == CarCalibrationResult.SAVED) {
            val fit = checkNotNull(run.validated)
            if (basis == null) { matrix = fit; entry?.let { store?.write(it,fit) } }
            else { rawMatrix = fit; basis.key(entry,mode)?.let { store?.write(it,fit) } }
        }
        complete(result,run.reason,run.verificationErrorPx,run.cornerErrorPx)
        return true
    }

    private fun complete(result: CarCalibrationResult,reason: CarCalibrationReason,residual: Int,cornerResidual: Int = -1) {
        clearCapture()
        mutableStatus.value = status.value.copy(step=-1,result=result,reason=reason,
            calibrated=rawMatrix != null || usesLegacyFit(),awaitingResult=rawEnabled)
        diagnostic("car_calibration result=${result.name} reason=${reason.name} cornerPx=$cornerResidual verificationPx=$residual")
    }

    private fun clearCapture() { capture = null; captureBasis = null; presentedStep = -1 }
    private fun usesLegacyFit() = matrix != null && !rawEnabled
    private fun validSecond(x:Int,y:Int,geometry:CarGeometry) = (x == -1 && y == -1) || geometry.accepts(x,y)
    private fun transform(x:Int,y:Int,x2:Int,y2:Int,map:(Int,Int)->Pair<Int,Int>):IntArray {
        val (a,b) = map(x,y)
        if (x2 < 0) return intArrayOf(a,b,-1,-1)
        val (c,d) = map(x2,y2)
        return intArrayOf(a,b,c,d)
    }
    private fun applyLegacy(g:CarGeometry,x:Int,y:Int,fit:CarTouchFit?):Pair<Int,Int> =
        if (fit == null) (x+dx).coerceIn(0,g.width-1) to (y+dy).coerceIn(0,g.height-1)
        else g.pixels(fit.apply(g.normalized(x,y)))
}

internal class CarInputDiagnosticGate {
    private var last:Long? = null
    private var lastRaw:Long? = null
    private val seenBases = mutableSetOf<String>()

    @Synchronized fun accept(summary:String, now:Long):Boolean {
        if (summary.length > 130) return false
        if (summary.startsWith("iccoa_basis ")) {
            if (seenBases.size >= 4 || summary in seenBases) return false
            val dims = basis.matchEntire(summary)?.groupValues?.drop(1)?.map { it.toInt() } ?: return false
            if (!dims.take(2).all { it in 0..8192 } || !dims.drop(2).all { it in 2..8192 }) return false
            seenBases += summary; return true
        }
        if (raw.matches(summary)) {
            if (lastRaw?.let { now - it < 5000 } == true) return false
            lastRaw = now; return true
        }
        if (!format.matches(summary) || last?.let { now - it < 5000 } == true) return false
        last = now; return true
    }
    companion object {
        private val basis = Regex("iccoa_basis sw([0-9]{1,4}) sh([0-9]{1,4}) vw([0-9]{1,4}) vh([0-9]{1,4})")
        private val format = Regex("iccoa_input d[0-9]{1,6} u[0-9]{1,6} m[0-9]{1,6} c[0-9]{1,6} bad[0-9]{1,6} coal[0-9]{1,6} drop[0-9]{1,6} wait[0-9]{1,5} ms[0-9]{1,5}")
        private val raw = Regex("iccoa_raw n[0-9]{1,6} rx[0-9]{1,6} ry[0-9]{1,6} vx[0-9]{1,6} vy[0-9]{1,6} clip[0-9]{1,6} short[0-9]{1,6} moved[0-9]{1,6}")
    }
}
