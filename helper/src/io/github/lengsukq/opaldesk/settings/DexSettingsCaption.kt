package io.github.lengsukq.opaldesk.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.l10n.packString
import io.github.lengsukq.opaldesk.bar.*
import io.github.lengsukq.opaldesk.compositor.*
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.ui.*

@Composable
internal fun DexSettingsCaption(
    ui: WorkspaceUiState, width: Dp, title: String, maximized: Boolean,
    controls: CaptionControls, onDrag: (Offset) -> Unit, onEditBar: () -> Unit,
) {
    val density = LocalDensity.current
    // The same accepted height (including legacy fallback) supplies both the grip and the traffic lights.
    val chrome = LocalWorkspaceWindowChrome.current
    val profile by ProfileConfigStore.stateFlow.collectAsState()
    val ctx = LocalContext.current
    val layouts by BarLayoutStore.observe(ctx).collectAsState()
    val swapped by AppPrefs.swapWindowHeaderButtonsFlow.collectAsState()
    val layout = layouts[BarKind.WINDOW] ?: BarComponentRegistry.default(BarKind.WINDOW, swapped)
    val widthPx = with(density) { width.roundToPx() }
    val heightPx = chrome.captionPx(density)
    val height = with(density) { heightPx.toDp() }
    val scale = chrome.contentScale(density)
    val focused = ui.dexSettingsFocused
    val fillLabel = packStringResource(if (maximized) R.string.taskbar_ctx_restore_size else R.string.taskbar_ctx_maximize)
    val menuTitle = packStringResource(R.string.window_minimal_settings)
    val plan = remember(layout, width, scale, chrome.minimal) {
        if (chrome.minimal) null else WindowHeaderPolicy.resolve(layout, width.value, false, true, scale)
    }
    key(profile.activeSlotId, profile.loadRevision, chrome, widthPx) {
        var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
        var holding by remember { mutableStateOf(false) }
        var mounted by remember { mutableStateOf(true) }
        DisposableEffect(Unit) { onDispose { mounted = false } }
        fun openMenu(anchor: Offset) {
            if (!mounted || !ui.dexSettingsFocused || !ui.canPresentSettings()) return
            val valid = { mounted && ui.dexSettingsFocused && ui.canPresentSettings() }
            val actions = settingsCaptionActions(plan, maximized, controls, onEditBar) { ctx.packString(it) }
            ui.openWindowHeaderMenu(WindowHeaderMenuRequest(null, anchor,
                actions.map { a -> a.copy(run = { if (valid()) a.run() }) }, valid, menuTitle))
        }
        val gestures = settingsCaptionGestures(chrome.minimal, { coords }, { coords = it }, { holding = it },
            onDrag, controls.fill, ::openMenu)
        if (chrome.minimal) {
            MinimalWindowHeader(WindowRect(0, 0, widthPx, heightPx), height, scale, 0, widthPx, focused,
                holding, title, fillLabel, onSettings = {
                    coords?.takeIf { it.isAttached }?.let {
                        openMenu(it.localToRoot(Offset(it.size.width / 2f, it.size.height.toFloat())))
                    }
                }, onFill = controls.fill, dragModifier = gestures)
        } else if (plan != null) {
            val bg by animateColorAsState(if (focused) OpalPalette.GlassHeaderFocused else OpalPalette.GlassHeaderUnfocused,
                DesktopMotionStyle.FOCUS.spec(LocalDesktopChromeAppearance.current), label = "settingsCaptionBackground")
            ClassicWindowCaption(height, scale, bg, gestures) {
                ClassicWindowCaptionItems(plan, title, focused, maximized, controls, ::openMenu, icon = {
                    OpalGlyphIcon(ChromeGlyph.CONTROL_CENTER, tint = OpalPalette.TextSecondary, size = 16.dp)
                })
            }
        }
    }
}

internal fun settingsCaptionActions(
    plan: WindowHeaderLayoutPlan?, maximized: Boolean, controls: CaptionControls, onEdit: () -> Unit, label: (Int) -> String,
): List<WindowHeaderAction> {
    val commands = mapOf(WindowHeaderCommand.BACK to controls.back, WindowHeaderCommand.MINIMIZE to controls.minimize,
        WindowHeaderCommand.CLOSE to controls.close)
    val hidden = plan?.overflowCommands(commands.keys) ?: commands.keys.toList()
    return buildList {
        for (command in hidden.filter { it != WindowHeaderCommand.CLOSE })
            add(WindowHeaderAction(label(command.labelRes), icon = command.icon, run = commands.getValue(command)))
        add(WindowHeaderAction(label(if (maximized) R.string.taskbar_ctx_restore_size else R.string.taskbar_ctx_maximize),
            icon = if (maximized) WindowMenuIcon.RESTORE else WindowMenuIcon.MAXIMIZE, run = controls.fill))
        add(WindowHeaderAction(label(R.string.window_chrome_size), icon = WindowMenuIcon.CONTROL_CENTER, run = onEdit))
        if (WindowHeaderCommand.CLOSE in hidden)
            add(WindowHeaderAction(label(R.string.window_action_close), dividerBefore = true,
                icon = WindowMenuIcon.CLOSE, run = controls.close))
    }
}
