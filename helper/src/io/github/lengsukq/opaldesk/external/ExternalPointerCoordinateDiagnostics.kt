package io.github.lengsukq.opaldesk.external

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore

/** Bounded diagnostic evidence of the coordinate space Android actually delivers. */
internal class ExternalPointerCoordinateDiagnostics {
    private val samples = ExternalPointerSampleGate()

    fun record(view: View, event: MotionEvent, path: String, consumed: Boolean) {
        if (event.deviceId <= 0 || event.pointerCount == 0 ||
            !event.isFromSource(InputDevice.SOURCE_CLASS_POINTER) &&
            !event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)) return
        val session = ExternalTrackpadBridge.sessionFlow.value
        if (!session.isPhysicalActive || session.isRemoteCastDisplay ||
            session.displayId != view.display?.displayId) return
        val action = event.actionMasked
        val movement = action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_HOVER_MOVE
        val boundary = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP ||
            action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_HOVER_ENTER
        if (!movement && !boundary) return
        if (!samples.allow(movement, SystemClock.uptimeMillis())) return
        // Diagnostics must never change an input result, even if an input device disconnected.
        runCatching {
            val device = event.device ?: return
            if (device.isVirtual || device.name.startsWith("OpalDesk Virtual")) return
            val relative = path == "capture" || event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)
            val data = sampledPointerMotion(relative, event.x, event.y,
                event.getAxisValue(MotionEvent.AXIS_RELATIVE_X), event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y))
            val region = if (relative) "relative" else
                "${coordinateRegion(event.x, view.width)},${coordinateRegion(event.y, view.height)}"
            OpalLogStore.i(
                "DisplayDiag",
                "external_pointer display=${session.displayId} mode=${session.mode} path=$path consumed=$consumed" +
                    " action=$action source=0x${event.source.toString(16)} deviceSource=0x${device.sources.toString(16)}" +
                    " tool=${event.getToolType(0)} axisX=${range(device, event, MotionEvent.AXIS_X)}" +
                    " axisY=${range(device, event, MotionEvent.AXIS_Y)}" +
                    " deltaX=${range(device, event, MotionEvent.AXIS_RELATIVE_X)}" +
                    " deltaY=${range(device, event, MotionEvent.AXIS_RELATIVE_Y)}" +
                    " surface=${view.width}x${view.height} displaySize=${session.widthPx}x${session.heightPx} region=$region" +
                    " hostFocused=${view.hasWindowFocus()} hostCaptured=${view.hasPointerCapture()} " +
                    "buttonsHeld=${event.buttonState != 0} motion=$data",
            )
        }
    }

    private fun range(device: InputDevice, event: MotionEvent, axis: Int): String =
        device.getMotionRange(axis, event.source)?.let { "${it.min}..${it.max}" } ?: "-"
}

internal class ExternalPointerSampleGate {
    private var lastMovement: Long? = null
    private var lastBoundary: Long? = null

    fun allow(movement: Boolean, nowMs: Long): Boolean {
        val last = if (movement) lastMovement else lastBoundary
        if (last != null && nowMs - last < SAMPLE_INTERVAL_MS) return false
        if (movement) lastMovement = nowMs else lastBoundary = nowMs
        return true
    }

    private companion object {
        const val SAMPLE_INTERVAL_MS = 3000L
    }
}

// Only a coarse region is retained; no exact touch coordinates, device name, or descriptor.
internal fun sampledPointerMotion(relative: Boolean, x: Float, y: Float, dx: Float, dy: Float): String {
    fun moving(a: Float, b: Float) = a.isFinite() && b.isFinite() && (a != 0f || b != 0f)
    return when {
        moving(dx, dy) -> "relative_axes"
        relative && moving(x, y) -> "relative_xy"
        relative -> "relative_zero"
        else -> "absolute"
    }
}

internal fun coordinateRegion(position: Float, extent: Int): String = when {
    extent <= 0 || !position.isFinite() -> "unknown"
    position < 0f || position >= extent -> "outside"
    position < extent / 3f -> "low"
    position >= extent * (2f / 3f) -> "high"
    else -> "middle"
}
