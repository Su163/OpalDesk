package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.ui.OpalPalette

/** One bottom-end affordance for both workspace chrome and the unscaled canvas overlay. */
internal object WindowCornerGrip {
    val hitSize = 26.dp
    private val inset = 6.dp
    private val extent = 11.dp
    private val stroke = 1.4.dp

    @Composable
    fun color(focused: Boolean): Color = if (focused) OpalPalette.TextSecondary.copy(alpha = .72f)
        else OpalPalette.TextMuted.copy(alpha = .42f)

    fun draw(scope: DrawScope, color: Color) = with(scope) {
        val end = Offset(size.width - inset.toPx(), size.height - inset.toPx())
        val glyph = minOf(extent.toPx(), end.x, end.y)
        if (glyph <= 0f) return@with
        fun line(fraction: Float) {
            val delta = glyph * fraction
            drawLine(color, end - Offset(delta, 0f), end - Offset(0f, delta), stroke.toPx(), StrokeCap.Round)
        }
        line(.78f)
        line(.38f)
    }
}
