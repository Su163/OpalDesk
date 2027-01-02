package io.github.lengsukq.opaldesk.plugins

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Normalized inside the encoded picture, not handset dp or the child app's viewport. */
internal data class CarPoint(val x: Double, val y: Double)
internal data class CarGeometry(val width: Int, val height: Int, val fps: Int, val dpi: Int, val densityUnsupported:Boolean = false) {
    fun accepts(x: Int, y: Int) = x in 0 until width && y in 0 until height
    fun normalized(x: Int, y: Int) = CarPoint(x.toDouble() / (width - 1), y.toDouble() / (height - 1))
    fun pixels(p: CarPoint) = (p.x * (width - 1)).roundToInt().coerceIn(0,width-1) to
        (p.y * (height - 1)).roundToInt().coerceIn(0,height-1)
    fun distance(a: CarPoint, b: CarPoint) = hypot((a.x-b.x)*(width-1), (a.y-b.y)*(height-1))
    val tolerance get() = max(10.0, min(width,height)*0.035)
}

internal data class CarFitEstimate(val fit:CarTouchFit?, val reason:CarCalibrationReason, val residualPx:Int=-1)

private fun errorBucket(error:Double) = ((error / 8.0).roundToInt()*8).coerceIn(0,8192)

internal data class CarTouchFit(val xx: Double, val xy: Double, val x0: Double,
                                 val yx: Double, val yy: Double, val y0: Double) {
    fun apply(p: CarPoint) = CarPoint(xx*p.x + xy*p.y + x0, yx*p.x + yy*p.y + y0)
    fun serialize() = listOf(xx,xy,x0,yx,yy,y0).joinToString(",")
    private fun plausible() = listOf(xx,xy,x0,yx,yy,y0).all { it.isFinite() && abs(it) <= 5.0 } &&
        abs(xx*yy - xy*yx) in 0.15..8.0

    companion object {
        val targets = listOf(CarPoint(.12,.15),CarPoint(.88,.15),CarPoint(.88,.85),CarPoint(.12,.85))
        // Intentionally off-center: a reversed/rotated transform must also work away from the center.
        val check = CarPoint(.59,.42)
        fun deserialize(text: String?): CarTouchFit? {
            if (text == null || text.length > 200) return null
            val v = text.split(',').map { it.toDoubleOrNull() ?: return null }
            if (v.size != 6) return null
            return CarTouchFit(v[0],v[1],v[2],v[3],v[4],v[5]).takeIf { it.plausible() }
        }

        /** Overdetermined affine least squares; reject collapsed or inconsistent corner samples. */
        fun solve(points: List<CarPoint>, geometry: CarGeometry): CarTouchFit? = estimate(points,geometry).fit

        fun estimate(points:List<CarPoint>,geometry:CarGeometry):CarFitEstimate {
            val invalid = CarFitEstimate(null,CarCalibrationReason.CORNERS)
            if (points.size != targets.size || points.any { it.x !in 0.0..1.0 || it.y !in 0.0..1.0 }) return invalid
            val cx = points.map { it.x }.average()
            val cy = points.map { it.y }.average()
            val xx = points.sumOf { (it.x-cx)*(it.x-cx) }
            val yy = points.sumOf { (it.y-cy)*(it.y-cy) }
            val xy = points.sumOf { (it.x-cx)*(it.y-cy) }
            val det = xx*yy - xy*xy
            if (det < .008) return invalid
            fun axis(component: (CarPoint)->Double): DoubleArray {
                val center = targets.map(component).average()
                val ax = points.indices.sumOf { (points[it].x-cx)*(component(targets[it])-center) }
                val ay = points.indices.sumOf { (points[it].y-cy)*(component(targets[it])-center) }
                val a = (ax*yy-ay*xy)/det
                val b = (ay*xx-ax*xy)/det
                return doubleArrayOf(a,b,center-a*cx-b*cy)
            }
            val x = axis { it.x }; val y = axis { it.y }
            val fit = CarTouchFit(x[0],x[1],x[2],y[0],y[1],y[2])
            if (!fit.plausible()) return invalid
            val residual = points.indices.maxOf { i -> geometry.distance(fit.apply(points[i]),targets[i]) }
            return if (residual <= geometry.tolerance) CarFitEstimate(fit,CarCalibrationReason.NONE,errorBucket(residual))
            else CarFitEstimate(null,CarCalibrationReason.CORNER_RESIDUAL,errorBucket(residual))
        }
    }
}

internal enum class CarCalibrationResult { NONE, SAVED, RETRY, CANCELLED }
internal enum class CarCalibrationReason { NONE, CORNERS, CORNER_RESIDUAL, VERIFICATION, BASIS_CHANGED }
internal class CarTouchRun(private val g: CarGeometry, private val input: CarGeometry = g) {
    private val corners = mutableListOf<CarPoint>()
    private var trial: CarTouchFit? = null
    private var down: CarPoint? = null
    private var invalid = false
    val target get() = CarTouchFit.targets.getOrNull(corners.size) ?: CarTouchFit.check
    val step get() = corners.size
    var validated: CarTouchFit? = null
        private set
    var reason = CarCalibrationReason.NONE
        private set
    var verificationErrorPx = -1
        private set
    var cornerErrorPx = -1
        private set

    /** One uninterrupted single-finger tap per target. A fifth independent tap must pass. */
    fun event(action: Int, x: Int, y: Int, extraContact: Boolean): CarCalibrationResult {
        val kind = action and 255
        if (kind == 3) { down = null; invalid = true; return CarCalibrationResult.NONE }
        val good = input.accepts(x,y) && !extraContact
        val point = if (good) input.normalized(x,y) else null
        if (kind == 0) { down = point; invalid = !good; return CarCalibrationResult.NONE }
        val start = down ?: return CarCalibrationResult.NONE
        if (point == null || kind !in 1..2 || g.distance(point,start) > g.tolerance) invalid = true
        if (kind != 1) return CarCalibrationResult.NONE
        down = null
        if (invalid || point == null) return CarCalibrationResult.NONE
        if (corners.size < CarTouchFit.targets.size) {
            corners += start
            if (corners.size < CarTouchFit.targets.size) return CarCalibrationResult.NONE
            val estimate = CarTouchFit.estimate(corners,g)
            trial = estimate.fit
            cornerErrorPx = estimate.residualPx
            reason = estimate.reason
            return if (trial != null) CarCalibrationResult.NONE else CarCalibrationResult.RETRY
        }
        val result = trial ?: return CarCalibrationResult.RETRY
        val error = g.distance(result.apply(start),CarTouchFit.check)
        verificationErrorPx = errorBucket(error)
        if (error > g.tolerance) {
            reason = CarCalibrationReason.VERIFICATION
            return CarCalibrationResult.RETRY
        }
        validated = result
        return CarCalibrationResult.SAVED
    }
}
