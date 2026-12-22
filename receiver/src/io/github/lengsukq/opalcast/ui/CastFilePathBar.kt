package io.github.lengsukq.opalcast.ui

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opaldesk.l10n.packString

internal object CastFileLocations {
    const val STORAGE = "/sdcard"
    private val roots = listOf(STORAGE, "/storage/emulated/0")
    private fun root(path: String) = roots.firstOrNull { path == it || path.startsWith("$it/") }
    fun allowed(path: String) = root(path) != null && path.split('/').drop(1).all { it.isNotEmpty() && it != "." && it != ".." }
    fun parent(path: String): String? = if (!allowed(path) || path == root(path)) null else path.substringBeforeLast('/')
    fun crumbs(path: String): List<String> =
        if (!allowed(path)) emptyList() else generateSequence(path, ::parent).toList().asReversed()
}

/** One committed listing. A failed or disconnected request must not replace only its path or rows. */
internal class CastFileDirectory<T>(savedPath: String? = null) {
    private var listing = (savedPath?.takeIf(CastFileLocations::allowed) ?: CastFileLocations.STORAGE) to emptyList<T>()
    val path get() = listing.first
    val entries get() = listing.second
    fun commit(path: String, rows: List<T>, sameSession: Boolean): Boolean {
        if (!sameSession || !CastFileLocations.allowed(path)) return false
        listing = path to rows
        return true
    }
}

internal class CastFilePathBar(private val activity: Activity, private val pal: OpalCastPalette,
                               private val navigate: (String) -> Unit) : HorizontalScrollView(activity) {
    private val trail = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private var current: Pair<String, Boolean>? = null
    init { isHorizontalScrollBarEnabled = false; addView(trail) }

    fun display(path: String, enabled: Boolean) {
        if (current == (path to enabled)) return
        current = path to enabled
        trail.removeAllViews()
        val crumbs = CastFileLocations.crumbs(path)
        val label = { s: String -> if (s == crumbs.first()) activity.packString(R.string.cast_file_storage) else s.substringAfterLast('/') }
        val inner = if (crumbs.size > 3) crumbs.subList(1, crumbs.lastIndex - 1) else emptyList()
        for ((i, crumb) in crumbs.withIndex()) {
            if (crumb in inner && crumb != inner.first()) continue
            if (i > 0) trail.addView(TextView(activity).apply { text = " › "; setTextColor(pal.inkMuted); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
            if (crumb in inner) {
                trail.addView(OpalCastTheme.buildPillButton(activity, "…", pal.chipBg, pal.accent) {
                    OpalCastTheme.dialogBuilder(activity).setTitle(R.string.cast_file_ancestors)
                        .setItems(inner.map(label).toTypedArray()) { _, which -> navigate(inner[which]) }
                        .setNegativeButton(android.R.string.cancel, null).show()
                }.apply { isEnabled = enabled; contentDescription = activity.packString(R.string.cast_file_ancestors) })
            } else if (i != crumbs.lastIndex) {
                trail.addView(OpalCastTheme.buildPillButton(activity, label(crumb), pal.chipBg, pal.accent) { navigate(crumb) }
                    .apply { isEnabled = enabled })
            } else {
                trail.addView(TextView(activity).apply { text=label(crumb); setTextColor(pal.inkPrimary); gravity=Gravity.CENTER_VERTICAL })
            }
        }
    }
}
