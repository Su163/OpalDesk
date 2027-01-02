package io.github.lengsukq.opaldesk.plugins

internal enum class CarTouchBasisMode(val setting: String) {
    AUTO("auto"), DECLARED("declared"), VIDEO("video");
    companion object {
        fun parse(value: String?) = entries.firstOrNull { it.setting == value } ?: AUTO
    }
}

/** Source may use reported dimensions OR encoded dimensions.
 * Keep raw points intact in their common bounded reference until an independent fit is verified. */
internal data class CarRawTouchBasis(val width: Int, val height: Int, val output: CarGeometry) {
    val declaredWidth = width.takeIf { it > 0 } ?: output.width
    val declaredHeight = height.takeIf { it > 0 } ?: output.height
    val reference = output.copy(width = maxOf(declaredWidth, output.width), height = maxOf(declaredHeight, output.height))
    fun accepts(x: Int, y: Int) = reference.accepts(x,y)
    fun acceptsUnverified(x:Int,y:Int,mode:CarTouchBasisMode):Boolean {
        val width = if (mode == CarTouchBasisMode.VIDEO) output.width else declaredWidth
        val height = if (mode == CarTouchBasisMode.VIDEO) output.height else declaredHeight
        return x in 0 until width && y in 0 until height
    }
    fun key(legacy: String?, mode: CarTouchBasisMode) =
        legacy?.let { "$it:raw:$width:$height:${mode.setting}" }
    fun mapUnverified(x: Int, y: Int, mode: CarTouchBasisMode): Pair<Int,Int> {
        val w = if (mode == CarTouchBasisMode.VIDEO) output.width else declaredWidth
        val h = if (mode == CarTouchBasisMode.VIDEO) output.height else declaredHeight
        return (x.toLong()*output.width/w).toInt().coerceIn(0,output.width-1) to
            (y.toLong()*output.height/h).toInt().coerceIn(0,output.height-1)
    }

    companion object {
        fun create(width: Int,height: Int,output: CarGeometry): CarRawTouchBasis? =
            if ((width == 0 || width in 2..8192) && (height == 0 || height in 2..8192))
                CarRawTouchBasis(width,height,output) else null
    }
}
