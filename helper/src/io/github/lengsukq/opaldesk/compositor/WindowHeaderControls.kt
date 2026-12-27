package io.github.lengsukq.opaldesk.compositor

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.protocol.AppProfileKey
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.DesktopStyledAppIcon
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText

internal data class WindowHeaderControls(
    val close: () -> Unit,
    val minimize: () -> Unit,
    val fullscreen: () -> Unit,
    val back: () -> Unit,
    val dpi: (() -> Unit)?,
    val toggleFill: () -> Unit,
    val trueFullscreen: () -> Unit,
    val togglePin: () -> Unit,
    val snap: (String) -> Unit,
    val reload: () -> Unit,
    val sizeShortcuts: () -> List<WindowHeaderAction>,
)

internal fun buildWindowHeaderActions(
    label: (Int) -> String, controls: WindowHeaderControls, plan: WindowHeaderLayoutPlan?,
    pinned: Boolean, filled: Boolean, stage: Boolean, useStandard: (() -> Unit)? = null,
    canvas: Boolean = false, currentPresentation: String? = null,
): List<WindowHeaderAction> = buildList {
    val callbacks = buildMap {
        put(WindowHeaderCommand.CLOSE, controls.close)
        put(WindowHeaderCommand.MINIMIZE, controls.minimize)
        put(WindowHeaderCommand.FULLSCREEN, if (plan == null) controls.trueFullscreen else controls.fullscreen)
        put(WindowHeaderCommand.BACK, controls.back)
        controls.dpi?.let { put(WindowHeaderCommand.DPI, it) }
    }
    val commands = plan?.overflowCommands(callbacks.keys) ?: listOf(
        WindowHeaderCommand.BACK, WindowHeaderCommand.MINIMIZE, WindowHeaderCommand.FULLSCREEN, WindowHeaderCommand.DPI,
    ).filter { it in callbacks }
    commands.filterNot { it == WindowHeaderCommand.CLOSE }.forEach {
        add(WindowHeaderAction(label(it.labelRes), icon = it.icon, run = callbacks.getValue(it)))
    }
    add(WindowHeaderAction(label(R.string.window_header_pin), selected = pinned, icon = WindowMenuIcon.PIN, run = controls.togglePin))
    if (!canvas) {
        // Snapping and maximizing belong to the one-screen desktop; Canvas expresses room with its camera.
        add(WindowHeaderAction(label(R.string.taskbar_ctx_snap_left), icon = WindowMenuIcon.SNAP_LEFT,
            selected = !stage && currentPresentation == BridgeProtocol.Presentation.SNAP_LEFT) {
            controls.snap(BridgeProtocol.Presentation.SNAP_LEFT)
        })
        add(WindowHeaderAction(label(R.string.taskbar_ctx_snap_right), icon = WindowMenuIcon.SNAP_RIGHT,
            selected = !stage && currentPresentation == BridgeProtocol.Presentation.SNAP_RIGHT) {
            controls.snap(BridgeProtocol.Presentation.SNAP_RIGHT)
        })
        add(WindowHeaderAction(label(if (filled) R.string.taskbar_ctx_restore_size else R.string.taskbar_ctx_maximize),
            icon = if (filled) WindowMenuIcon.RESTORE else WindowMenuIcon.MAXIMIZE, run = controls.toggleFill))
        if (stage && plan != null) add(WindowHeaderAction(label(R.string.stage_true_fullscreen),
            icon = WindowMenuIcon.MAXIMIZE, run = controls.trueFullscreen))
        addAll(controls.sizeShortcuts())
    }
    add(WindowHeaderAction(label(R.string.window_header_reload), dividerBefore = true,
        icon = WindowMenuIcon.RELOAD, run = controls.reload))
    useStandard?.let { add(WindowHeaderAction(label(R.string.window_minimal_standard), run = it)) }
    if (plan == null || WindowHeaderCommand.CLOSE in commands) add(WindowHeaderAction(label(R.string.window_action_close), dividerBefore = true,
        icon = WindowMenuIcon.CLOSE, run = controls.close))
}

@Composable
internal fun StandardWindowHeaderControls(
    ctx: Context, window: CompositorWindow, plan: WindowHeaderLayoutPlan, icon: ImageBitmap?,
    controls: WindowHeaderControls, onMore: (Offset) -> Unit,
) {
    ClassicWindowCaptionItems(plan, window.title, window.focused, window.isFullscreen,
        CaptionControls(controls.close, controls.minimize, controls.fullscreen, controls.back, controls.dpi),
        onMore, icon = {
            if (icon != null) DesktopStyledAppIcon(
                bitmap = icon, preserveProfileBadge = window.isSecondaryProfile, contentDescription = window.title,
                modifier = Modifier.size(16.dp).clip(RoundedCornerShape(4.dp)),
            )
        }, titleSuffix = { if (window.isSecondaryProfile) ProfileBadge(ctx, window) })
}

@Composable
private fun ProfileBadge(ctx: Context, window: CompositorWindow) {
    val label = AppCatalogRepository.formatProfileBadge(ctx, window.profileType, window.userId)
    val color = when (AppProfileKey.normalizeProfileType(window.profileType, window.userId)) {
        AppProfileKey.PROFILE_CLONE -> OpalPalette.AccentAmber
        AppProfileKey.PROFILE_WORK -> OpalPalette.AccentBlue
        else -> Color(0xFF8B5CF6)
    }
    Spacer(Modifier.width(5.dp))
    val shape = RoundedCornerShape(5.dp)
    Box(Modifier.clip(shape).background(color.copy(alpha = .18f)).border(.6.dp, color.copy(alpha = .55f), shape)
        .padding(horizontal = 5.dp, vertical = 1.dp)) {
        OpalText(label, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
    }
}
