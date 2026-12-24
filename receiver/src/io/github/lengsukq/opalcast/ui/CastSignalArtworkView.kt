package io.github.lengsukq.opalcast.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View

/**
 * The Opal mark: a luminous pebble suspended in the cast signal, shared by the
 * Android receiver and desktop lobby. Decorative only; heading text names the feature.
 */
internal class CastSignalArtworkView(context: Context, private val pal: OpalCastPalette) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wanted = (104 * density).toInt()
        setMeasuredDimension(resolveSize(wanted, widthMeasureSpec), resolveSize(wanted, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w * 0.50f
        val cy = h * 0.51f
        val unit = minOf(w, h)

        paint.shader = RadialGradient(cx, cy, unit * .52f, intArrayOf(withAlpha(pal.accent, 0.20f), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, unit * .52f, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density * 1.05f
        paint.color = withAlpha(pal.accent, if (pal.isDark) .36f else .25f)
        canvas.drawOval(cx - unit * .43f, cy - unit * .18f, cx + unit * .43f, cy + unit * .18f, paint)
        canvas.save()
        canvas.rotate(-32f, cx, cy)
        canvas.drawOval(cx - unit * .39f, cy - unit * .30f, cx + unit * .39f, cy + unit * .30f, paint)
        paint.color = withAlpha(pal.secondaryAccent, .22f)
        canvas.drawOval(cx - unit * .31f, cy - unit * .39f, cx + unit * .31f, cy + unit * .39f, paint)
        canvas.restore()

        val gem = Path()
        gem.moveTo(cx, cy - unit * .265f)
        gem.cubicTo(cx + unit * .15f, cy - unit * .22f, cx + unit * .29f, cy - unit * .07f, cx + unit * .235f, cy + unit * .065f)
        gem.cubicTo(cx + unit * .20f, cy + unit * .19f, cx + unit * .075f, cy + unit * .26f, cx, cy + unit * .295f)
        gem.cubicTo(cx - unit * .135f, cy + unit * .25f, cx - unit * .27f, cy + unit * .113f, cx - unit * .24f, cy - unit * .04f)
        gem.cubicTo(cx - unit * .22f, cy - unit * .16f, cx - unit * .098f, cy - unit * .22f, cx, cy - unit * .265f)
        gem.close()
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(cx - unit * .24f, cy - unit * .25f, cx + unit * .23f, cy + unit * .28f,
            intArrayOf(Color.rgb(232, 255, 245), Color.rgb(115, 222, 211), Color.rgb(29, 127, 145), Color.rgb(45, 75, 123)),
            floatArrayOf(0f, .30f, .66f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPath(gem, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density * 1.1f
        paint.color = withAlpha(Color.WHITE, if (pal.isDark) .50f else .78f)
        canvas.drawPath(gem, paint)
        canvas.save()
        canvas.clipPath(gem)
        paint.style = Paint.Style.FILL
        paint.color = withAlpha(Color.WHITE, .38f)
        canvas.drawOval(cx - unit * .17f, cy - unit * .23f, cx + unit * .045f, cy - unit * .075f, paint)
        paint.color = withAlpha(Color.WHITE, .12f)
        canvas.drawOval(cx - unit * .12f, cy + unit * .03f, cx + unit * .29f, cy + unit * .35f, paint)
        canvas.restore()

        // Three points on the orbit represent phone, display and the link between them.
        val points = arrayOf(Triple(cx - unit * .365f, cy + unit * .09f, pal.accent), Triple(cx + unit * .32f, cy - unit * .20f, pal.secondaryAccent), Triple(cx + unit * .16f, cy + unit * .34f, pal.amber))
        points.forEachIndexed { index, (x, y, tone) ->
            paint.style = Paint.Style.FILL
            paint.color = withAlpha(tone, .18f)
            canvas.drawCircle(x, y, unit * if (index == 1) .09f else .065f, paint)
            paint.color = tone
            canvas.drawCircle(x, y, unit * if (index == 1) .037f else .024f, paint)
        }
        val glint = unit * .055f
        paint.strokeWidth = density * 1.25f
        paint.color = withAlpha(Color.WHITE, .75f)
        canvas.drawLine(cx + unit * .215f, cy - unit * .265f - glint, cx + unit * .215f, cy - unit * .265f + glint, paint)
        canvas.drawLine(cx + unit * .215f - glint, cy - unit * .265f, cx + unit * .215f + glint, cy - unit * .265f, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx + unit * .215f, cy - unit * .265f, density * 1.35f, paint)
    }

    private fun withAlpha(color: Int, alpha: Float): Int =
        Color.argb((Color.alpha(color) * alpha).toInt(), Color.red(color), Color.green(color), Color.blue(color))
}
