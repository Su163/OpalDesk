package io.github.lengsukq.opalcast.ui

import android.content.Intent
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.net.BackgroundDevicePool
import io.github.lengsukq.opaldesk.l10n.packString

internal fun CastHomeActivity.addWorkspaceDeviceTools(
    pal: OpalCastPalette,
    host: String,
    port: Int,
    title: String,
    sheet: CastTouchGamepadSheet,
) {
    // Device Tools Card (2-per-row)
    val tools = buildSectionCard(pal, packString(R.string.cast_device_tools), packString(R.string.cast_device_tools_hint))
    deviceDetail.addView(tools, cardMargins())
    val background = BackgroundDevicePool.snapshot(host, port)
    val backgroundLabel = when (background?.state) {
        BackgroundDevicePool.State.ONLINE -> R.string.background_online
        BackgroundDevicePool.State.CONNECTING -> R.string.background_connecting
        BackgroundDevicePool.State.FAILED -> R.string.background_failed
        BackgroundDevicePool.State.OFFLINE -> R.string.background_offline
        null -> R.string.background_connect
    }
    val toolRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val isOnline = background?.state == BackgroundDevicePool.State.ONLINE
    toolRow.addView(
        OpalCastTheme.buildPillButton(this, getString(backgroundLabel), pal.chipBg, pal.inkPrimary, pal.border, bold = false) {
            if (!BackgroundDevicePool.toggle(this, host, port, title)) {
                Toast.makeText(this, packString(R.string.background_limit), Toast.LENGTH_SHORT).show()
            }
        }.apply { tag = "background" },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            if (isOnline) marginEnd = dp(8)
        },
    )
    if (isOnline) {
        toolRow.addView(
            OpalCastTheme.buildPillButton(this, packString(R.string.remote_files_title), pal.secondarySoft, pal.secondaryAccent, pal.secondaryAccent) {
                val fingerprint = BackgroundDevicePool.fingerprint(host, port) ?: return@buildPillButton
                startActivity(Intent(this, RemoteFilesActivity::class.java).apply {
                    putExtra("host", host); putExtra("port", port); putExtra("name", title)
                    putExtra("fingerprint", fingerprint)
                    data = android.net.Uri.parse("opalcast-files://device/$fingerprint")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
                })
            }.apply { tag = "files" },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
    }
    tools.addView(toolRow, tightCardMargins())
    if (isOnline && BackgroundDevicePool.touchGamepadPort(host, port) != null) {
        tools.addView(OpalCastTheme.buildPillButton(this,
            touchGamepadLabel(this),
            pal.secondarySoft, pal.secondaryAccent, pal.secondaryAccent) {
            sheet.open(BackgroundDevicePool.touchGamepadPort(host, port))
        }, tightCardMargins())
    }

}
