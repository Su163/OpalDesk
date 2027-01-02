package io.github.lengsukq.opaldesk.plugins

import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class CarTouchStatus(val owner: Long = 0, val geometry: CarGeometry? = null,
    val attached: Boolean = false, val actualDpi: Int = 0, val calibrated: Boolean = false,
    val persistent: Boolean = false, val step: Int = -1, val result: CarCalibrationResult = CarCalibrationResult.NONE)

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
    private var capture: CarTouchRun? = null
    private var presentedStep = -1
    private var dx = 0
    private var dy = 0
    private val consumed = IntArray(0)

    @Synchronized fun ticket() = ++epoch
    @Synchronized fun open(owner: Long, storage: CarTouchStore, g: CarGeometry, token: String,
                           offsetX: Int, offsetY: Int, current: ()->Boolean): Boolean {
        if (!current() || owner < ticket) return false
        ticket = owner
        store = storage
        entry = carTouchStorageKey(token,g)
        matrix = entry?.let(storage::read)
        capture = null; presentedStep = -1
        dx = offsetX.coerceIn(-100,100); dy = offsetY.coerceIn(-100,100)
        mutableStatus.value = CarTouchStatus(owner,g,calibrated=matrix != null,persistent=entry != null)
        diagnostic("car_output ${g.width}x${g.height}@${g.fps} dpi=${g.dpi} calibrated=${matrix != null}")
        return true
    }
    @Synchronized fun end(owner: Long) {
        if (status.value.owner != owner) return
        capture = null; matrix = null; store = null; entry = null; presentedStep = -1
        mutableStatus.value = CarTouchStatus()
    }
    @Synchronized fun rendered(owner: Long, attached: Boolean, actualDpi: Int = 0) {
        val s = status.value
        if (s.owner != owner || owner == 0L) return
        if (!attached && s.step >= 0) stop(owner)
        mutableStatus.value = status.value.copy(attached=attached,actualDpi=if(attached) actualDpi else 0)
    }
    @Synchronized fun start(owner: Long) {
        val s = status.value
        if (s.owner != owner || !s.attached || s.step >= 0) return
        val g = s.geometry ?: return
        capture = CarTouchRun(g); presentedStep = -1
        mutableStatus.value = s.copy(step=0,result=CarCalibrationResult.NONE)
    }
    @Synchronized fun presented(owner: Long, step: Int) {
        if (status.value.owner == owner && status.value.step == step) presentedStep = step
    }
    @Synchronized fun stop(owner: Long) {
        val s = status.value
        if (s.owner != owner || s.step < 0) return
        capture = null; presentedStep = -1
        mutableStatus.value = s.copy(step=-1,result=CarCalibrationResult.CANCELLED)
    }
    @Synchronized fun reset(owner: Long) {
        val s = status.value
        if (s.owner != owner || s.step >= 0) return
        entry?.let { store?.write(it,null) }
        matrix = null; mutableStatus.value = s.copy(calibrated=false,result=CarCalibrationResult.NONE)
    }

    @Synchronized fun route(owner: Long, action: Int, x: Int, y: Int, x2: Int, y2: Int): IntArray {
        val s = status.value
        val g = s.geometry ?: return consumed
        if (s.owner != owner) return consumed
        val run = capture
        if (run != null) {
            if (presentedStep != run.step || !s.attached) return consumed
            val result = run.event(action,x,y,x2 != -1 || y2 != -1)
            if (result == CarCalibrationResult.NONE) {
                if (s.step != run.step) { presentedStep = -1; mutableStatus.value = s.copy(step=run.step) }
                return consumed
            }
            if (result == CarCalibrationResult.SAVED) {
                matrix = checkNotNull(run.validated)
                entry?.let { store?.write(it,matrix) }
            }
            capture = null; presentedStep = -1
            mutableStatus.value = s.copy(step=-1,result=result,calibrated=matrix != null)
            diagnostic("car_calibration result=${result.name}")
            return consumed
        }
        if (!g.accepts(x,y) || ((x2 != -1 || y2 != -1) && !g.accepts(x2,y2))) return consumed
        val result = intArrayOf(x,y,x2,y2)
        fun point(i: Int) {
            val fit = matrix
            if (fit == null) {
                result[i]=(result[i]+dx).coerceIn(0,g.width-1)
                result[i+1]=(result[i+1]+dy).coerceIn(0,g.height-1)
            } else {
                val (px,py)=g.pixels(fit.apply(g.normalized(result[i],result[i+1])))
                result[i]=px; result[i+1]=py
            }
        }
        point(0); if (x2 >= 0) point(2)
        return result
    }
}

internal class CarInputDiagnosticGate {
    private var last:Long? = null
    private val seenBases = mutableSetOf<String>()
    private var lastBasis:Long? = null
    @Synchronized fun accept(summary:String, now:Long):Boolean {
        if (summary.length > 130) return false
        if (summary.startsWith("iccoa_basis ")) {
            if (seenBases.size >= 4 || summary in seenBases || lastBasis?.let { now-it < 500 } == true) return false
            val dims = basis.matchEntire(summary)?.groupValues?.drop(1)?.map { it.toInt() } ?: return false
            if (!(dims[0] == 0 && dims[1] == 0 || dims.take(2).all { it in 1..8192 }) ||
                !dims.drop(2).all { it in 2..8192 }) return false
            seenBases += summary; lastBasis = now; return true
        }
        if (!format.matches(summary) || last?.let { now - it < 5000 } == true) return false
        last = now; return true
    }
    companion object {
        private val basis = Regex("iccoa_basis sw([0-9]{1,4}) sh([0-9]{1,4}) vw([0-9]{1,4}) vh([0-9]{1,4})")
        private val format = Regex("iccoa_input d[0-9]{1,6} u[0-9]{1,6} m[0-9]{1,6} c[0-9]{1,6} bad[0-9]{1,6} coal[0-9]{1,6} drop[0-9]{1,6} wait[0-9]{1,5} ms[0-9]{1,5}")
    }
}
