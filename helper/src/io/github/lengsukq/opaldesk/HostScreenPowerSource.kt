package io.github.lengsukq.opaldesk

/** Diagnostic attribution only; these values never grant or deny a power request. */
enum class HostScreenPowerSource {
    MANUAL, QUICK_TILE, AUTO_BLACKOUT, SCREEN_ON_BROADCAST, USER_PRESENT_BROADCAST,
    KEY_INTERNAL, KEY_EXTERNAL, KEY_VIRTUAL, KEY_UNKNOWN, LOCAL_TOUCH_GESTURE,
    LOCAL_DESKTOP_EXIT, EXTERNAL_DESKTOP_EXIT, EXTERNAL_DISPLAY_REMOVED, AUTO_BLACKOUT_DISPOSE,
    PHONE_TRACKPAD, INPUT_RESCUE;

    companion object {
        internal fun keyDevice(present: Boolean, external: Boolean, virtual: Boolean): HostScreenPowerSource = when {
            !present -> KEY_UNKNOWN
            virtual -> KEY_VIRTUAL
            external -> KEY_EXTERNAL
            else -> KEY_INTERNAL
        }
    }
}
