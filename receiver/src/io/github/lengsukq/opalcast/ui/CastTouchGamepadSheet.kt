package io.github.lengsukq.opalcast.ui

import android.app.Activity
import android.content.Context
import android.os.Build
import io.github.lengsukq.opaldesk.gamepadpanel.TouchGamepadDialog
import io.github.lengsukq.opaldesk.gamepadpanel.TouchGamepadPort
import io.github.lengsukq.opaldesk.l10n.packText

internal fun touchGamepadLabel(context: Context): String {
    val configuration = context.resources.configuration
    @Suppress("DEPRECATION")
    val locale = if (Build.VERSION.SDK_INT >= 24) configuration.locales[0] else configuration.locale
    return packText("cast.touch_gamepad", "Touch gamepad", "虚拟手柄", locale.language == "zh")
}

internal class CastTouchGamepadSheet(private val activity: Activity) {
    private var dialog: TouchGamepadDialog? = null

    fun open(port: TouchGamepadPort?) {
        if (port != null) show(port)
    }

    fun preview() = show(null)

    private fun show(port: TouchGamepadPort?) {
        if (activity.isFinishing) return
        close()
        TouchGamepadDialog(activity, port).also { panel ->
            dialog = panel
            panel.setOnDismissListener { if (dialog === panel) dialog = null }
            panel.show()
        }
    }

    fun close() { dialog?.dismiss() }
}
