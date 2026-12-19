package io.github.lengsukq.opaldesk.compositor

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.DesktopActivity
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.DisplayAndInputPrefs
import io.github.lengsukq.opaldesk.prefs.LocalDesktopOrientation

internal val LocalDesktopOrientation.labelRes: Int get() = when (this) {
    LocalDesktopOrientation.SYSTEM -> R.string.common_follow_system
    LocalDesktopOrientation.LANDSCAPE -> R.string.taskbar_cc_orient_land
    LocalDesktopOrientation.PORTRAIT -> R.string.taskbar_cc_orient_port
}

internal class LocalDesktopOrientationControl(
    val selected: LocalDesktopOrientation,
    val select: (LocalDesktopOrientation) -> Unit,
)

@Composable
internal fun localDesktopOrientationControl(): LocalDesktopOrientationControl {
    val ctx = LocalContext.current
    val host = remember(ctx) { ControlCenterActions.findActivity(ctx) as? DesktopActivity }
    val preference by DisplayAndInputPrefs.localDesktopOrientation.collectAsState()
    val selected = if (host?.landscapeShortcut == true) LocalDesktopOrientation.LANDSCAPE else preference
    return remember(ctx, host, selected) {
        LocalDesktopOrientationControl(selected) { next ->
            // A direct choice, including the already saved default, ends the one-shot shortcut.
            host?.clearLandscapeShortcut()
            DisplayAndInputPrefs.setLocalDesktopOrientation(ctx, next)
        }
    }
}

/** Read-only, and observed only while a fullscreen app is actually requesting a direction. */
@Composable
internal fun systemAllowsPlaybackRotation(watch: Boolean): Boolean {
    if (!watch) return false
    val resolver = LocalContext.current.applicationContext.contentResolver
    return produceState(false, resolver) {
        fun read() {
            value = try {
                Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
            } catch (_: SecurityException) { false }
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = read()
        }
        val registered = try {
            resolver.registerContentObserver(Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false, observer)
            true
        } catch (_: SecurityException) { false }
        if (registered) {
            read()
            awaitDispose { resolver.unregisterContentObserver(observer) }
        }
    }.value
}
