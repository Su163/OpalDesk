package io.github.lengsukq.opaldesk.compositor

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyle
import io.github.lengsukq.opaldesk.ui.*
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun WorkspaceChromeOnboarding(
    ui: WorkspaceUiState, profile: ProfileStoreState, owner: WorkspaceBinding, fullscreen: Boolean,
) {
    val memory = ui.memory
    if (profile.workingConfig.windowChromeStyle != null || !ui.workspaceModeResolved ||
        ui.multitaskRequested || fullscreen || memory.busy || owner.grant.remoteDisplayId > 0 ||
        ui.consumedLaunchRequest == null || !memory.current(owner)) return

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember(owner) { mutableStateOf(false) }
    val failure = stringResource(R.string.window_chrome_save_failed)
    fun persist(style: WindowChromeStyle) {
        if (saving || !memory.current(owner) || ui.multitaskRequested) return
        saving = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                ProfileConfigStore.setWindowChromeStyle(ctx, owner.slot, owner.revision, style, true) {
                    memory.current(owner) && !ui.multitaskRequested && BridgeClient.remoteStatusFlow.value.let {
                        !it.connected && !it.moonlightActive
                    }
                }
            }
            if (!result && memory.current(owner)) Toast.makeText(ctx, failure, Toast.LENGTH_SHORT).show()
            saving = false
        }
    }

    OpalPortalDialog(modalKey = "window-chrome-slot-${owner.slot}-${owner.revision}",
        dismissible = !saving, onDismissRequest = { persist(WindowChromeStyle.STANDARD) }) {
        WorkspaceChromeChoice(profile.workingConfig.name, saving, onChoose = ::persist)
    }
}

@Composable
internal fun WorkspaceChromeChoice(slotName: String, saving: Boolean, onChoose: (WindowChromeStyle) -> Unit) {
    var selected by remember { mutableStateOf(WindowChromeStyle.STANDARD) }
    BoxWithConstraints(Modifier.fillMaxSize().background(OpalPalette.ScrimColor)
        .pointerInput(Unit) { detectTapGestures { } }.padding(16.dp), contentAlignment = Alignment.Center) {
        val stackActions = maxWidth < 355.dp
        OpalGlassCard(
            modifier = Modifier.widthIn(max = 496.dp).fillMaxWidth().heightIn(max = maxHeight),
            cornerRadius = 24.dp, fillColor = OpalPalette.GlassPopover, contentPadding = PaddingValues(18.dp),
        ) {
            Column(Modifier.desktopVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OpalText(stringResource(R.string.window_chrome_setup_title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                OpalText(stringResource(R.string.window_chrome_setup_scope, slotName),
                    fontSize = 12.sp, color = OpalPalette.TextSecondary)
                BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
                    if (maxWidth < 310.dp) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            WindowChromeStyle.entries.forEach { style ->
                                ChromePreviewChoice(style, selected, saving, Modifier.fillMaxWidth()) { selected = style }
                            }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WindowChromeStyle.entries.forEach { style ->
                                ChromePreviewChoice(style, selected, saving, Modifier.weight(1f)) { selected = style }
                            }
                        }
                    }
                }
                val actions: @Composable () -> Unit = {
                    OpalButton(stringResource(R.string.window_chrome_skip), onClick = { onChoose(WindowChromeStyle.STANDARD) },
                        filled = false, enabled = !saving)
                    OpalButton(stringResource(R.string.window_chrome_apply), onClick = { onChoose(selected) }, enabled = !saving)
                }
                if (stackActions) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(6.dp)) { actions() }
                else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) { actions() }
            }
        }
    }
}

@Composable
private fun ChromePreviewChoice(
    style: WindowChromeStyle, selected: WindowChromeStyle, saving: Boolean, modifier: Modifier, onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val active = selected == style
    val primary = OpalPalette.AccentBlue
    val minimal = style == WindowChromeStyle.MINIMAL
    Column(modifier.border(1.dp, if (active) primary else OpalPalette.BorderSubtle, shape)
        .background(if (active) OpalPalette.ChipActiveFill else OpalPalette.ChipFill, shape)
        .selectable(active, enabled = !saving, role = Role.RadioButton, onClick = onClick)
        .padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SlotChromePreview(minimal, primary)
        OpalText(stringResource(if (minimal) R.string.window_chrome_minimal else R.string.window_chrome_standard),
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        OpalText(stringResource(if (minimal) R.string.window_chrome_minimal_hint else R.string.window_chrome_standard_hint),
            fontSize = 11.sp, color = OpalPalette.TextSecondary)
    }
}

@Composable
private fun SlotChromePreview(minimal: Boolean, accent: Color) {
    val surface = OpalPalette.WindowCanvasBg
    val header = OpalPalette.GlassHeaderFocused
    val rim = OpalPalette.BorderSubtle
    val grip = OpalPalette.TextSecondary
    Canvas(Modifier.fillMaxWidth().height(84.dp)) {
        val w = size.width
        val h = size.height
        drawRoundRect(Brush.linearGradient(listOf(accent.copy(alpha = .23f), surface)),
            cornerRadius = CornerRadius(7.dp.toPx()))
        drawRoundRect(header, Offset(w * .07f, h * .09f), Size(w * .86f, h * .08f), CornerRadius(3.dp.toPx()))
        drawRoundRect(rim, Offset(w * .17f, h * .22f), Size(w * .66f, h * .55f), CornerRadius(6.dp.toPx()))
        drawRoundRect(surface, Offset(w * .18f, h * .23f), Size(w * .64f, h * .53f), CornerRadius(5.dp.toPx()))
        if (minimal) {
            drawRoundRect(grip, Offset(w * .44f, h * .28f), Size(w * .12f, 2.dp.toPx()), CornerRadius(2.dp.toPx()))
            drawLine(grip, Offset(w * .77f, h * .72f), Offset(w * .80f, h * .66f), 1.dp.toPx())
        } else {
            drawRoundRect(header, Offset(w * .18f, h * .23f), Size(w * .64f, h * .13f), CornerRadius(2.dp.toPx()))
            listOf(Color(0xFFFF605C), Color(0xFFFFBD44), Color(0xFF00CA4E)).forEachIndexed { i, color ->
                drawCircle(color, 1.7.dp.toPx(), Offset(w * (.22f + i * .047f), h * .30f))
            }
        }
        drawRoundRect(header, Offset(w * .30f, h * .83f), Size(w * .40f, h * .10f), CornerRadius(3.dp.toPx()))
        repeat(5) { i ->
            drawCircle(accent.copy(alpha = .64f), 2.dp.toPx(), Offset(w * (.35f + i * .075f), h * .88f))
        }
    }
}
