package io.github.lengsukq.opaldesk.external

import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset

/** A genuine local HID press may arrive just before Android gives this window focus.
 * Keep no injected input and no historic click: only a button still physically held
 * when this exact controller regains focus is eligible to begin a remote contact. */
internal class PendingPhoneMousePress {
    data class Geometry(val width: Int, val height: Int, val output: PhoneOutputSize)
    data class Press(
        val deviceId: Int,
        val downTime: Long,
        val deadline: Long,
        val deviceIdentity: String,
        val authority: Any,
        val geometry: Geometry,
        val down: Offset,
        val latest: Offset,
    )

    private var press: Press? = null
    val active: Boolean get() = press != null

    fun begin(deviceId: Int, downTime: Long, now: Long, authority: Any, geometry: Geometry,
              position: Offset, eventTime: Long = downTime, deviceIdentity: String = ""): Boolean {
        if (downTime <= 0L || eventTime < downTime || eventTime > now || now - downTime > WAIT_FOR_FOCUS_MS) return false
        press = Press(deviceId, downTime, downTime + WAIT_FOR_FOCUS_MS, deviceIdentity, authority, geometry, position, position)
        return true
    }

    fun expire(now: Long) {
        if (press?.let { now > it.deadline } == true) clear()
    }

    fun belongsTo(deviceId: Int): Boolean = press?.deviceId == deviceId

    fun matches(deviceId: Int, downTime: Long): Boolean =
        press?.let { it.deviceId == deviceId && it.downTime == downTime } == true

    fun valid(authority: Any?, geometry: Geometry, now: Long): Boolean =
        press?.let { it.authority === authority && it.geometry == geometry && now <= it.deadline } == true

    /** Returns true only if the event proves the same button is still held. */
    fun observe(action: Int, device: Int, time: Long, buttons: Int, position: Offset?,
                authority: Any?, geometry: Geometry, now: Long): Boolean {
        if (!belongsTo(device) || position == null || !valid(authority, geometry, now)) {
            clear()
            return false
        }
        return when (action) {
            MotionEvent.ACTION_MOVE -> {
                if (!matches(device, time) || buttons != MotionEvent.BUTTON_PRIMARY) {
                    clear()
                    false
                } else {
                    press = press?.copy(latest = position)
                    true
                }
            }
            MotionEvent.ACTION_BUTTON_PRESS -> {
                val held = matches(device, time) && buttons == MotionEvent.BUTTON_PRIMARY
                if (!held) clear()
                held
            }
            MotionEvent.ACTION_HOVER_EXIT -> false // Position already validated; not a release.
            else -> { clear(); false } // UP, CANCEL, BUTTON_RELEASE, new DOWN, hover/scroll.
        }
    }

    /** Consumes exactly one still-held press. No repeat, even after another focus callback. */
    fun take(authority: Any?, geometry: Geometry, now: Long): Press? {
        val ready = press?.takeIf { valid(authority, geometry, now) }
        clear()
        return ready
    }

    fun clearDevice(id: Int) { if (belongsTo(id)) clear() }

    fun clear() { press = null }

    private companion object { const val WAIT_FOR_FOCUS_MS = 300L }
}
