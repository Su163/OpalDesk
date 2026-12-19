package io.github.lengsukq.opaldesk.prefs

import android.content.pm.ActivityInfo

/** Activity-only policy for the local workstation. Never rotate the system, a cast, or an external display. */
internal enum class LocalDesktopOrientation(val stored: String) {
    SYSTEM("system"), LANDSCAPE("landscape"), PORTRAIT("portrait");

    fun next(): LocalDesktopOrientation = entries[(ordinal + 1) % entries.size]

    fun requested(playbackDirection: Int = 0, systemAutoRotation: Boolean = false): Int = when (this) {
        LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        SYSTEM -> when (if (systemAutoRotation) playbackDirection else 0) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_USER
        }
    }

    companion object {
        fun fromStorage(value: String?): LocalDesktopOrientation =
            entries.firstOrNull { it.stored == value } ?: SYSTEM
    }
}
