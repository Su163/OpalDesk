package io.github.lengsukq.opaldesk.external

import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore

/** Compose, its embedded TextureViews and its input targets all use the same logical pixels.
 * Android applies the inverse child matrix for touch/mouse dispatch; events outside the
 * fitted canvas cannot click an edge control. The real device and other apps are untouched. */
internal class LocalCanvasFrame(context: Context, private val renderer: View) : FrameLayout(context) {
    private var requested: CustomResolutionSpec? = null
    private var applied: LocalCanvasViewport? = null

    init {
        setBackgroundColor(Color.BLACK)
        addView(renderer)
        renderer.pivotX = 0f
        renderer.pivotY = 0f
    }

    fun rendererPoint(x: Float, y: Float) = applied?.rendererPoint(x, y)

    fun bind(spec: CustomResolutionSpec?) {
        if (spec == requested) return
        requested = spec
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val hostW = MeasureSpec.getSize(widthMeasureSpec)
        val hostH = MeasureSpec.getSize(heightMeasureSpec)
        val plan = LocalCanvasViewport.fit(hostW, hostH, requested)
        renderer.measure(MeasureSpec.makeMeasureSpec(plan.width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(plan.height, MeasureSpec.EXACTLY))
        setMeasuredDimension(hostW, hostH)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val plan = LocalCanvasViewport.fit(right - left, bottom - top, requested)
        renderer.layout(0, 0, plan.width, plan.height)
        renderer.scaleX = plan.scale
        renderer.scaleY = plan.scale
        renderer.translationX = plan.left
        renderer.translationY = plan.top
        if (applied != plan) {
            applied = plan
            OpalLogStore.i("LocalCanvas", "panel=${right - left}x${bottom - top} canvas=${plan.width}x${plan.height} scale=${plan.scale}")
        }
    }
}
