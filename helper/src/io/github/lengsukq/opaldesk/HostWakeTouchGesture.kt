package io.github.lengsukq.opaldesk

import android.content.Context
import android.view.Display
import android.view.GestureDetector
import android.view.InputDevice
import android.view.MotionEvent

/** The visible fallback and the physical screen guard both accept gestures from the phone, not a desk peripheral. */
internal class HostWakeTouchGesture(private val context: Context, private val wake: () -> Unit) {
    private var deviceId: Int? = null
    private var detector: GestureDetector? = null

    fun consume(event: MotionEvent, displayId: Int?): Boolean {
        val device = event.device
        if (!accepts(displayId, event.source, device?.isExternal == true, device?.isVirtual == true)) return true
        if (deviceId != event.deviceId || detector == null) {
            deviceId = event.deviceId
            detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    val origin = runCatching {
                        val sourceDevice = e.device
                        HostScreenPowerSource.keyDevice(sourceDevice != null,
                            sourceDevice?.isExternal == true, sourceDevice?.isVirtual == true)
                    }.getOrDefault(HostScreenPowerSource.KEY_UNKNOWN)
                    io.github.lengsukq.opaldesk.diagnostics.OpalLogStore.i("ScreenPower",
                        "double_tap device=${origin.name.removePrefix("KEY_")} input=${if (e.isFromSource(InputDevice.SOURCE_STYLUS)) "stylus" else "touch"}")
                    wake()
                    return true
                }
            }).apply { setIsLongpressEnabled(false) }
        }
        detector?.onTouchEvent(event)
        return true
    }

    companion object {
        fun accepts(displayId: Int?, source: Int, external: Boolean, virtual: Boolean): Boolean {
            if (displayId != Display.DEFAULT_DISPLAY || external || virtual) return false
            return (source and InputDevice.SOURCE_TOUCHSCREEN) == InputDevice.SOURCE_TOUCHSCREEN ||
                (source and InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS
        }
    }
}
