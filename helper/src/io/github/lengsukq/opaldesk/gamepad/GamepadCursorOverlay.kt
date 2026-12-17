package io.github.lengsukq.opaldesk.gamepad

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.View
import io.github.lengsukq.opaldesk.prefs.MousePointerPrefs
import io.github.lengsukq.opaldesk.prefs.SoftwareCursorScale
import kotlin.math.roundToInt

internal class GamepadCursorOverlay {
    private var onView: View? = null
    private var drawable: Cursor? = null

    fun show(view: View, x: Float, y: Float) {
        if (onView !== view) {
            hide()
            onView = view
            drawable = Cursor(view.resources.displayMetrics.density).also { view.overlay.add(it) }
        }
        drawable?.move(x, y, MousePointerPrefs.config.value.softwareCursorScale)
    }

    fun hide() {
        drawable?.let { onView?.overlay?.remove(it) }
        drawable = null
        onView = null
    }

    private class Cursor(density: Float) : Drawable() {
        private val baseSize = (24f * density).roundToInt().coerceIn(16, 96)
        private var scale = SoftwareCursorScale.DEFAULT
        private val hotspot get() = baseSize / ARTWORK_SIZE
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND }
        private val outline = Path().apply {
            moveTo(1f, 1f); lineTo(1f, 17f); lineTo(5.4f, 13.2f); lineTo(8.8f, 19.5f)
            lineTo(11f, 18.2f); lineTo(7.8f, 12.1f); lineTo(14.1f, 12.1f); close()
        }
        fun move(x: Float, y: Float, scale: Float) {
            val left = x.roundToInt()
            val top = y.roundToInt()
            val extent = (baseSize * scale).roundToInt().coerceAtLeast(baseSize)
            this.scale = scale
            setBounds(left, top, left + extent, top + extent)
            invalidateSelf()
        }
        override fun draw(canvas: Canvas) {
            val save = canvas.save()
            val offset = SoftwareCursorScale.artworkOffset(hotspot, scale)
            canvas.translate(bounds.left + offset, bounds.top + offset)
            val artworkScale = baseSize * scale / ARTWORK_SIZE
            canvas.scale(artworkScale, artworkScale)
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            canvas.drawPath(outline, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.35f
            paint.color = Color.BLACK
            canvas.drawPath(outline, paint)
            canvas.restoreToCount(save)
        }
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Deprecated("Deprecated in Drawable")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

        private companion object {
            const val ARTWORK_SIZE = 24f
        }
    }
}
