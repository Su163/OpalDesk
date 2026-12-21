package io.github.lengsukq.opaldesk.ui

import android.graphics.Point
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize

internal data class DisplayPairSizes(val host: IntSize, val external: IntSize)

@Composable
internal fun rememberDisplayPairSizes(externalDisplayId: Int): DisplayPairSizes {
    val context = LocalContext.current.applicationContext
    val manager = remember(context) { context.getSystemService(DisplayManager::class.java) }
    fun current() = DisplayPairSizes(
        host = readDisplaySize(manager, Display.DEFAULT_DISPLAY, IntSize(1440, 900)),
        external = readDisplaySize(manager, externalDisplayId, IntSize(1920, 1080)),
    )
    var sizes by remember(manager, externalDisplayId) { mutableStateOf(current()) }
    DisposableEffect(manager, externalDisplayId) {
        val listener = object : DisplayManager.DisplayListener {
            private fun refresh(id: Int) {
                if (id == Display.DEFAULT_DISPLAY || id == externalDisplayId) sizes = current()
            }
            override fun onDisplayAdded(id: Int) = refresh(id)
            override fun onDisplayRemoved(id: Int) = refresh(id)
            override fun onDisplayChanged(id: Int) = refresh(id)
        }
        manager?.registerDisplayListener(listener, null)
        sizes = current()
        onDispose { manager?.unregisterDisplayListener(listener) }
    }
    return sizes
}

@Suppress("DEPRECATION")
private fun readDisplaySize(manager: DisplayManager?, id: Int, fallback: IntSize): IntSize {
    if (id < 0) return fallback
    val display = manager?.getDisplay(id) ?: return fallback
    val point = Point()
    display.getRealSize(point)
    return if (point.x > 0 && point.y > 0) IntSize(point.x, point.y) else fallback
}
