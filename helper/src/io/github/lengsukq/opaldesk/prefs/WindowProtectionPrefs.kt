package io.github.lengsukq.opaldesk.prefs

import android.content.Context

/**
 * Host-owned long-term policy. The daemon owns whether the live window is currently protected;
 * this store only remembers which app/user pairs the user wants protected after a later launch.
 * It never stores a window, task, display or binding id.
 */
object WindowProtectionPrefs {
    private const val STORE = "opaldesk_window_protection"
    private const val KEY = "long_term_apps"

    private fun token(userId: Int, pkg: String) = "$userId|$pkg"

    fun isLongTerm(context: Context, userId: Int, pkg: String): Boolean =
        prefs(context).getStringSet(KEY, emptySet()).orEmpty().contains(token(userId, pkg))

    @Synchronized
    fun setLongTerm(context: Context, userId: Int, pkg: String, enabled: Boolean) {
        val current = prefs(context).getStringSet(KEY, emptySet()).orEmpty().toMutableSet()
        if (enabled) current.add(token(userId, pkg)) else current.remove(token(userId, pkg))
        prefs(context).edit().putStringSet(KEY, current).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
}
