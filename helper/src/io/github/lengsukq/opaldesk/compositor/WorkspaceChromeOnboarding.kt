package io.github.lengsukq.opaldesk.compositor

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.OnlineWallpaperFile
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyle
import io.github.lengsukq.opaldesk.prefs.WorkspaceSlotAppearance
import io.github.lengsukq.opaldesk.prefs.WorkspaceWallpaper
import io.github.lengsukq.opaldesk.settings.SlotOnlineWallpaperEntry
import io.github.lengsukq.opaldesk.ui.OnlineWallpaperPicker
import io.github.lengsukq.opaldesk.settings.SlotIconOptions
import io.github.lengsukq.opaldesk.settings.SlotWallpaperOptions
import io.github.lengsukq.opaldesk.settings.SlotWindowOptions
import io.github.lengsukq.opaldesk.ui.*
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun WorkspaceUiState.canOfferSlotAppearance(owner: WorkspaceBinding): Boolean =
    workspaceModeResolved && !multitaskRequested && !memory.busy && consumedLaunchRequest != null &&
        owner.grant.remoteDisplayId <= 0 && memory.current(owner) && !BridgeClient.statusFlow.value.restartRequired &&
        BridgeClient.remoteStatusFlow.value.let { !it.connected && !it.moonlightActive }

@Composable
internal fun WorkspaceChromeOnboarding(
    ui: WorkspaceUiState, profile: ProfileStoreState, owner: WorkspaceBinding, fullscreen: Boolean,
) {
    if (profile.workingConfig.windowChromeStyle != null || fullscreen || !ui.canOfferSlotAppearance(owner)) return

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember(owner) { mutableStateOf(false) }
    val failure = stringResource(R.string.window_chrome_save_failed)
    fun persist(appearance: WorkspaceSlotAppearance) {
        if (saving || !ui.canOfferSlotAppearance(owner)) return
        saving = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                ProfileConfigStore.updateSlotAppearance(ctx, owner.slot, owner.revision, true, verifyOwner = {
                    ui.canOfferSlotAppearance(owner) && BridgeClient.sceneFlow.value.visibleWindows.none { it.isFullscreen }
                }) { appearance }
            }
            if (!result && ui.canOfferSlotAppearance(owner)) Toast.makeText(ctx, failure, Toast.LENGTH_SHORT).show()
            saving = false
        }
    }

    val initial = profile.workingConfig.appearance.copy(windowChrome = WindowChromeStyle.STANDARD)
    OpalPortalDialog(modalKey = "window-chrome-slot-${owner.slot}-${owner.revision}",
        dismissible = !saving, onDismissRequest = { persist(initial) }) {
        WorkspaceChromeChoice(profile.workingConfig.name, initial, saving, onChoose = ::persist)
    }
}

@Composable
internal fun WorkspaceChromeChoice(
    slotName: String, initial: WorkspaceSlotAppearance, saving: Boolean, onChoose: (WorkspaceSlotAppearance) -> Unit,
) {
    val ctx = LocalContext.current
    var selected by remember(slotName, initial) { mutableStateOf(initial) }
    var showOnline by remember(slotName, initial) { mutableStateOf(false) }
    if (showOnline) OnlineWallpaperPicker(onDismiss = { showOnline = false }, onPicked = { path ->
        OnlineWallpaperFile.idFromPath(ctx, path)?.let {
            selected = selected.copy(wallpaper = WorkspaceWallpaper.ONLINE, onlineWallpaperId = it)
        }
        showOnline = false
    })
    BoxWithConstraints(Modifier.fillMaxSize().background(OpalPalette.ScrimColor)
        .pointerInput(Unit) { detectTapGestures { } }.padding(16.dp), contentAlignment = Alignment.Center) {
        val stackActions = maxWidth < (222 * LocalDensity.current.fontScale.coerceAtMost(1.7f)).dp
        OpalGlassCard(
            modifier = Modifier.widthIn(max = 502.dp).fillMaxWidth().heightIn(max = maxHeight),
            cornerRadius = 24.dp, fillColor = OpalPalette.GlassPopover, contentPadding = PaddingValues(16.dp),
        ) {
            Column(Modifier.weight(1f, fill = false).desktopVerticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OpalText(stringResource(R.string.window_chrome_setup_title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                OpalText(stringResource(R.string.window_chrome_setup_scope, slotName),
                    fontSize = 12.sp, color = OpalPalette.TextSecondary)
                SlotDesktopAppearancePreview(selected)
                SlotIconOptions(selected.barIcons, !saving) { selected = selected.copy(barIcons = it) }
                SlotWindowOptions(selected.windowChrome ?: WindowChromeStyle.STANDARD, !saving) { selected = selected.copy(windowChrome = it) }
                SlotWallpaperOptions(selected.wallpaper, !saving) { selected = selected.copy(wallpaper = it, onlineWallpaperId = null) }
                SlotOnlineWallpaperEntry(selected.wallpaper == WorkspaceWallpaper.ONLINE, !saving) { showOnline = true }
            }
            Spacer(Modifier.height(8.dp))
            WorkspaceChromeActions(stackActions, saving, skip = { onChoose(initial) }, apply = { onChoose(selected) })
        }
    }
}


@Composable
private fun WorkspaceChromeActions(stacked: Boolean, saving: Boolean, skip: () -> Unit, apply: () -> Unit) {
    val actions: @Composable () -> Unit = {
        OpalButton(stringResource(R.string.window_chrome_skip), onClick = skip, filled = false, enabled = !saving)
        OpalButton(stringResource(R.string.window_chrome_apply), onClick = apply, enabled = !saving)
    }
    if (stacked) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp)) { actions() }
    else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) { actions() }
}
