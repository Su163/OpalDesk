package io.github.lengsukq.opaldesk.prefs

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Save the preference, never a session, display ID, attached device, or input event. */
internal object SessionPeripheralPrefs {
    private const val KEY = "follow_workspace_peripherals"
    private const val DEFAULT_ENABLED = true
    private val state = MutableStateFlow(DEFAULT_ENABLED)
    val enabled = state.asStateFlow()

    @Synchronized
    fun hydrate(prefs: SharedPreferences) {
        state.value = prefs.getBoolean(KEY, DEFAULT_ENABLED)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        AppPrefs.sharedPrefs(context)?.let { setEnabled(it, enabled) }
    }

    @Synchronized
    internal fun setEnabled(prefs: SharedPreferences, enabled: Boolean) {
        prefs.edit().putBoolean(KEY, enabled).apply()
        state.value = enabled
    }
}
