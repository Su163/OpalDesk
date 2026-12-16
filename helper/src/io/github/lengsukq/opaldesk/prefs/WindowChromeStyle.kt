package io.github.lengsukq.opaldesk.prefs

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

enum class WindowChromeStyle {
    STANDARD, MINIMAL;

    internal companion object {
        fun fromSaved(value: String?): WindowChromeStyle? = when (value) {
            "UNSET" -> null
            MINIMAL.name -> MINIMAL
            else -> STANDARD // Existing profiles must keep their standard window controls.
        }
    }
}

@Composable
fun currentWindowChromeStyle(): WindowChromeStyle {
    val store = ProfileConfigStore.stateFlow
    val styles = remember(store) {
        store.map { it.workingConfig.windowChromeStyle ?: WindowChromeStyle.STANDARD }.distinctUntilChanged()
    }
    val style by styles.collectAsState(store.value.workingConfig.windowChromeStyle ?: WindowChromeStyle.STANDARD)
    return style
}

object WindowChromeStyleStore {
    fun setCurrentStyle(ctx: Context, style: WindowChromeStyle): Boolean {
        ProfileConfigStore.hydrate(ctx)
        val profile = ProfileConfigStore.stateFlow.value
        return ProfileConfigStore.setWindowChromeStyle(ctx, profile.activeSlotId, profile.loadRevision, style, false) { true }
    }
}
