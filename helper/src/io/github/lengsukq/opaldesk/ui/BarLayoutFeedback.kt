package io.github.lengsukq.opaldesk.ui

import android.content.Context
import android.widget.Toast
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.l10n.packString
import io.github.lengsukq.opaldesk.prefs.BarLayoutWrite

internal fun Context.showBarLayoutResult(result: BarLayoutWrite) {
    val message = when (result) {
        BarLayoutWrite.SAVED -> return
        BarLayoutWrite.DOCK_MOVED -> R.string.topbar_migrated_top_dock_toast
        BarLayoutWrite.EDGE_OCCUPIED -> R.string.topbar_blocks_top_dock_toast
        BarLayoutWrite.FAILED -> R.string.window_chrome_save_failed
    }
    Toast.makeText(this, packString(message), Toast.LENGTH_SHORT).show()
}
