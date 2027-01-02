package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.ui.packText

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.BridgeService
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.external.ExternalDisplayTransport
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus
import kotlin.math.abs
import kotlin.math.roundToInt
import io.github.lengsukq.opaldesk.l10n.packString

import io.github.lengsukq.opaldesk.ui.ConsoleSectionKeys as Keys
import androidx.compose.foundation.layout.width

internal enum class DisplayPage(val title: Int, val glyph: ChromeGlyph, vararg val anchors: String) {
    EXTERNAL(R.string.setting_external, ChromeGlyph.EXTERNAL_MONITOR, Keys.EXTERNAL_DISPLAY),
    RESOLUTION(R.string.setting_resolution, ChromeGlyph.CANVAS, Keys.CUSTOM_RESOLUTION, Keys.PER_APP_DPI),
    CAST(R.string.setting_cast, ChromeGlyph.WIFI, Keys.CAST_CONTROLS),
    INPUT(R.string.setting_input, ChromeGlyph.KEYBOARD, Keys.PERIPHERALS_WALLPAPER, Keys.KEYBOARD_SHORTCUTS, Keys.DEX_IME),
    APPEARANCE(R.string.setting_appearance, ChromeGlyph.APPS_GRID, Keys.APPEARANCE);

    companion object {
        fun forSection(key: String) = entries.firstOrNull { key in it.anchors }
    }
}

@Composable
fun ConsoleDisplaySettingsTab(
    status: DaemonStatus,
    remote: RemoteStreamStatus,
    extDisplay: BridgeService.ExternalDisplayInfo?,
    detectedExtDisplays: List<BridgeService.ExternalDisplayInfo> = emptyList(),
    onProjectSpecificDisplay: (Int, ExternalDisplayTransport, Boolean) -> Unit = { _, _, _ -> },
    onPickCustomWallpaper: () -> Unit,
    navController: ConsoleNavigationController? = null,
) {
    val ctx = LocalContext.current
    val themeMode by AppPrefs.themeModeFlow.collectAsState()
    val extUiScale by AppPrefs.externalUiScaleFlow.collectAsState()
    val trackpadSens by AppPrefs.trackpadSensitivityFlow.collectAsState()
    val wallpaperPreset by AppPrefs.wallpaperPresetFlow.collectAsState()
    val customWallpaperPath by AppPrefs.customWallpaperPathFlow.collectAsState()
    val mouseTarget by AppPrefs.mouseTargetFlow.collectAsState()
    val projectionMode by AppPrefs.externalProjectionModeFlow.collectAsState()
    val overscanPct by AppPrefs.externalOverscanPctFlow.collectAsState()
    var autoExtDisplay by remember { mutableStateOf(AppPrefs.isAutoExternalDisplayEnabled(ctx)) }
    val autoShowPhoneTrackpad by AppPrefs.autoShowPhoneTrackpadFlow.collectAsState()
    val autoBlackoutOnCast by AppPrefs.autoBlackoutOnCastFlow.collectAsState()
    val globalShortcutsEnabled by AppPrefs.globalShortcutsEnabledFlow.collectAsState()
    val disabledShortcutIds by AppPrefs.disabledShortcutIdsFlow.collectAsState()
    val dexImeDisplayMode by AppPrefs.dexImeDisplayModeFlow.collectAsState()
    val dexLockedImeId by AppPrefs.dexLockedImeIdFlow.collectAsState()
    val autoBridgeImeOnCast by AppPrefs.autoBridgeImeOnCastFlow.collectAsState()
    val imeState by BridgeClient.imeStateFlow.collectAsState()
    val profileState by ProfileConfigStore.stateFlow.collectAsState()
    val workingProfile = profileState.workingConfig
    val currentFps = workingProfile.targetFps
    val currentDpi = workingProfile.windowDpiScalePct
    val currentSupersample = workingProfile.displayPreferences.windowSupersampleMode ?: status.windowSupersampleMode
    val activeSlot = profileState.activeSavedSlot
    val slotAutoCustomResEnabled = !activeSlot.isLocalOnlySlot && activeSlot.autoCustomResolutionEnabled
    val slotNative1To1Enabled = !activeSlot.isLocalOnlySlot && activeSlot.externalNative1To1
    val slotCustomRes = activeSlot.customResolution
    val isDark = OpalPalette.isDark

    LaunchedEffect(Unit) {
        ProfileConfigStore.hydrate(ctx)
        AppPrefs.hydrateFlows(ctx)
    }

    val page = navController?.displayPage
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp /
        androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f) >= 840
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        val navigation: @Composable () -> Unit = {
            MacGlassSectionCard(contentPadding = PaddingValues(6.dp)) {
                DisplayPage.entries.forEachIndexed { index, item ->
                    if (index > 0) SettingsDivider()
                    SettingsLink(item.glyph, stringResource(item.title)) {
                        navController?.jumpToSection(1, item.anchors.first())
                    }
                }
            }
        }
        if (wide) Column(Modifier.width(268.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MacGlassSectionCard(contentPadding = PaddingValues(6.dp)) {
                SettingsLink(ChromeGlyph.CONTROL_CENTER, stringResource(R.string.display_fps_scale_title)) {
                    navController?.displayHome()
                }
            }
            navigation()
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (page != null) OpalText(stringResource(page.title), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            if (page == null) {
                MacGlassSectionCard(
                    modifier = Modifier.consoleSearchAnchor(navController, Keys.FPS_DPI),
                    contentPadding = PaddingValues(15.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        OpalText(text = stringResource(R.string.display_fps_scale_title), fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                        OpalText(activeSlot.name, Modifier.weight(1f), fontSize = 13.sp, color = OpalPalette.TextSecondary,
                            textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    }
                    Spacer(Modifier.height(10.dp))

                    SettingsDivider()
                    TargetFrameRatePicker(currentFps, activeSlot.id) { fps ->
                        BridgeClient.updateDisplayPrefsAsync(fps, currentDpi)
                    }

                    SettingsDivider()
                    val zh = ctx.resources.configuration.locales[0].language == "zh"
                    OpalNumericControl(
                        title = packText("ui.console_display_tab.window_dpi_scale.0b4a781f", "Window DPI scale", "窗口内容 DPI 缩放", zh),
                        value = currentDpi.toFloat(),
                        range = io.github.lengsukq.opaldesk.input.DisplayTuningBounds.MIN_DPI_SCALE_PERCENT.toFloat()..
                            io.github.lengsukq.opaldesk.input.DisplayTuningBounds.MAX_DPI_SCALE_PERCENT.toFloat(),
                        defaultValue = 100f, suffix = "%", step = 1f,
                        onCommit = { BridgeClient.updateDisplayPrefsAsync(currentFps, it.roundToInt()) },
                    )
                    SettingsDivider()
                    OpalNumericControl(title = stringResource(R.string.display_ui_scale_title), value = extUiScale,
                        range = io.github.lengsukq.opaldesk.prefs.DesktopScalePolicy.externalRange,
                        defaultValue = 1.25f, suffix = "%", displayFactor = 100f, decimals = 1,
                        onCommit = { AppPrefs.setExternalUiScale(ctx, it) })

                    SettingsDivider()
                    Spacer(Modifier.height(12.dp))
                    OpalText(text = stringResource(R.string.display_supersample_title), fontSize = 15.sp)
                    Spacer(Modifier.height(3.dp))
                    val supersampleHint = when (currentSupersample) {
                        BridgeProtocol.WindowSupersample.BALANCED ->
                            stringResource(R.string.display_supersample_balanced_hint)
                        BridgeProtocol.WindowSupersample.NATIVE_1X ->
                            stringResource(R.string.display_supersample_native_hint)
                        else ->
                            stringResource(R.string.display_supersample_compat_hint)
                    }
                    OpalText(text = supersampleHint, fontSize = 11.sp, color = OpalPalette.TextMuted)
                    Spacer(Modifier.height(5.dp))
                    val supersampleModes = listOf(
                        BridgeProtocol.WindowSupersample.COMPAT,
                        BridgeProtocol.WindowSupersample.BALANCED,
                        BridgeProtocol.WindowSupersample.NATIVE_1X,
                    )
                    val supersampleIdx = supersampleModes.indexOf(currentSupersample).let { if (it >= 0) it else 0 }
                    OpalSegmentedRow(
                        options = listOf(
                            stringResource(R.string.display_supersample_compat),
                            stringResource(R.string.display_supersample_balanced),
                            stringResource(R.string.display_supersample_native),
                        ),
                        selectedIndex = supersampleIdx,
                        onSelect = { idx ->
                            BridgeClient.updateDisplayPrefsAsync(
                                targetFps = currentFps,
                                windowDpiScalePct = currentDpi,
                                windowSupersampleMode = supersampleModes[idx],
                            )
                        },
                    )
                }
                if (!wide) navigation()
                // Top 2-Column Bento Quick Tiles (Smart Auto-Adapt + Host Physical Screen-Off)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DashboardBentoTile(
                        title = stringResource(R.string.display_smart_adapt_title),
                        subtitle = stringResource(R.string.display_smart_adapt_sub),
                        badgeText = stringResource(R.string.common_recommended),
                        accent = OpalPalette.AccentBlue,
                        active = true,
                        iconKind = 0,
                        onClick = {
                            if (!ProfileConfigStore.resetActiveResolutionToAuto(ctx, activeSlot.id, profileState.loadRevision)) {
                                Toast.makeText(ctx, R.string.local_canvas_save_failed, Toast.LENGTH_SHORT).show()
                                return@DashboardBentoTile
                            }
                            AppPrefs.setExternalUiScale(ctx, 1.25f)
                            AppPrefs.setTrackpadSensitivity(ctx, AppPrefs.DEFAULT_TRACKPAD_SENSITIVITY)

                            BridgeClient.updateDisplayPrefsAsync(targetFps = 0, windowDpiScalePct = 100)
                            if (extDisplay != null) {
                                BridgeClient.setExternalDisplayModeAsync(
                                    extDisplay.displayId,
                                    0,
                                    0,
                                    0f,
                                    scalingMode = BridgeProtocol.ExternalScaling.FORCE_SYSTEM_AUTO,
                                )
                            } else if (remote.connected) {
                                BridgeClient.setExternalDisplayModeAsync(-1, 0, 0, 0f)
                            }
                            Toast.makeText(ctx, ctx.packString(R.string.display_smart_adapt_toast), Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f),
                    )
                    DashboardBentoTile(
                        title = stringResource(if (status.hostScreenOff) R.string.dash_hero_screen_on else R.string.display_screen_off_title),
                        subtitle = stringResource(
                            if (status.hostScreenOff) io.github.lengsukq.opaldesk.hostScreenStateLabel(status)
                            else R.string.display_screen_off_sub_off,
                        ),
                        badgeText = stringResource(if (status.hostScreenOff) R.string.display_screen_off_badge_on else R.string.display_screen_off_badge_off),
                        accent = if (status.hostScreenOff) OpalPalette.AccentEmerald else OpalPalette.AccentCyan,
                        active = status.hostScreenOff,
                        iconKind = 1,
                        onClick = {
                            if (status.connected) {
                                toggleHostScreenPowerWithToast(ctx, screenOn = status.hostScreenOff)
                            } else {
                                Toast.makeText(ctx, ctx.packString(R.string.toast_activate_engine_first), Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

            }
            if (page == DisplayPage.APPEARANCE) {
                MacGlassSectionCard(
                    modifier = Modifier.consoleSearchAnchor(navController, Keys.APPEARANCE),
                    contentPadding = PaddingValues(15.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        OpalText(text = stringResource(R.string.display_appearance_title), fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                        OpalText(
                            text = when (themeMode) {
                                AppPrefs.THEME_DARK -> stringResource(R.string.display_theme_dark_glass)
                                AppPrefs.THEME_SYSTEM -> stringResource(R.string.common_follow_system)
                                else -> stringResource(R.string.display_theme_light_glass)
                            },
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = OpalPalette.TextSecondary,
                        )
                    }
                    Spacer(Modifier.height(9.dp))
                    OpalSegmentedRow(
                        options = listOf(
                            stringResource(R.string.common_light),
                            stringResource(R.string.common_follow_system),
                            stringResource(R.string.common_dark),
                        ),
                        selectedIndex = themeMode.coerceIn(AppPrefs.THEME_LIGHT, AppPrefs.THEME_DARK),
                        onSelect = { AppPrefs.setThemeMode(ctx, it) },
                    )
                }

                ConsoleWallpaperSettings(wallpaperPreset, customWallpaperPath, isDark, onPickCustomWallpaper)
            }
            if (page == DisplayPage.CAST) {
                MacGlassSectionCard(Modifier.consoleSearchAnchor(navController, Keys.CAST_CONTROLS)) {
                    val kbps by AppPrefs.castBitrateKbpsFlow.collectAsState()
                    CastBitrateControl(kbps) { AppPrefs.setCastBitrateKbps(ctx, it) }
                    SettingsDivider()
                    Spacer(Modifier.height(12.dp))
                    CastAudioQualitySetting()
                }
                MacGlassSectionCard {
                    OpalSwitchRow(
                        title = stringResource(R.string.display_auto_blackout_title),
                        subtitle = stringResource(R.string.display_auto_blackout_sub),
                        checked = autoBlackoutOnCast,
                        onCheckedChange = { enabled ->
                            AppPrefs.setAutoBlackoutOnCast(ctx, enabled)
                        },
                    )
                    CastBlackoutModeSetting()
                }
                MacGlassSectionCard {
                    CastEdgeDockSetting()
                    SettingsDivider()
                    CastToolbarVisibilitySetting()
                }
            }
            if (page == DisplayPage.EXTERNAL) {
                // 3. Collapsible: External Display & Wireless TV
                ConsoleExternalDisplayCard(
                    status = status,
                    extDisplay = extDisplay,
                    detectedExtDisplays = detectedExtDisplays,
                    autoExtDisplay = autoExtDisplay,
                    autoShowPhoneTrackpad = autoShowPhoneTrackpad,
                    projectionMode = projectionMode,
                    overscanPct = overscanPct,
                    navController = navController,
                    onAutoExtDisplayChange = {
                        autoExtDisplay = it
                        AppPrefs.setAutoExternalDisplayEnabled(ctx, it)
                    },
                    onProjectSpecificDisplay = onProjectSpecificDisplay,
                )
            }
            if (page == DisplayPage.RESOLUTION) {
                // 4. Collapsible: Custom Resolution & Refresh Rate
                val resolutionSummary = when {
                    activeSlot.isLocalOnlySlot -> formatSlotResolutionSummary(activeSlot, compact = true)
                    extDisplay != null -> formatCompactResolutionBadge(extDisplay.width, extDisplay.height, extDisplay.refreshRateHz)
                    remote.connected -> formatCompactResolutionBadge(
                        remote.width,
                        remote.height,
                        (remote.fpsX100 / 100f).roundToInt().coerceAtLeast(24),
                    )
                    slotAutoCustomResEnabled && slotCustomRes != null ->
                        formatCompactResolutionBadge(slotCustomRes.width, slotCustomRes.height, slotCustomRes.fps)
                    slotNative1To1Enabled -> stringResource(R.string.slot_res_native_1to1)
                    else -> stringResource(R.string.display_res_adaptive_edid)
                }
                OpalCollapsibleSectionCard(
                    title = stringResource(if (activeSlot.isLocalOnlySlot) R.string.local_canvas_title else R.string.display_res_section_title),
                    subtitle = stringResource(if (activeSlot.isLocalOnlySlot) R.string.local_canvas_explain else R.string.display_res_section_sub),
                    sectionKey = Keys.CUSTOM_RESOLUTION,
                    controller = navController,
                    summaryText = resolutionSummary,
                    summaryAccent = if (activeSlot.localCanvasResolution != null || extDisplay != null ||
                        remote.connected || slotAutoCustomResEnabled || slotNative1To1Enabled) {
                        OpalPalette.AccentCyan
                    } else {
                        OpalPalette.TextSecondary
                    },
                    defaultExpanded = false,
                ) {
                    OutputResolutionSectionContent(
                        extDisplay = extDisplay,
                        remote = remote,
                    )
                }

                // 5. Collapsible: Per-App & Global Custom DPI
                ConsolePerAppDpiCard(
                    profileState = profileState,
                    navController = navController,
                )
            }
            if (page == DisplayPage.INPUT) {
                // 6. Collapsible: Peripherals, Pointer Speed & Desktop Wallpaper
                ConsolePeripheralsWallpaperCard(
                    status = status,
                    extDisplay = extDisplay,
                    mouseTarget = mouseTarget,
                    trackpadSens = trackpadSens,
                    navController = navController,
                )

                // 7. Collapsible: Keyboard Shortcuts
                val activeShortcutCount = WorkstationShortcutCatalog.countActiveGlobalShortcuts(
                    globalShortcutsEnabled,
                    disabledShortcutIds,
                )
                val shortcutsSummary = if (!globalShortcutsEnabled || activeShortcutCount == 0) {
                    stringResource(R.string.common_disabled)
                } else {
                    stringResource(R.string.display_shortcuts_active_count, activeShortcutCount)
                }
                OpalCollapsibleSectionCard(
                    title = stringResource(R.string.display_shortcuts_title),
                    subtitle = stringResource(R.string.display_shortcuts_sub),
                    sectionKey = Keys.KEYBOARD_SHORTCUTS,
                    controller = navController,
                    summaryText = shortcutsSummary,
                    summaryAccent = if (globalShortcutsEnabled && activeShortcutCount > 0) {
                        OpalPalette.AccentEmerald
                    } else {
                        OpalPalette.TextMuted
                    },
                    defaultExpanded = false,
                ) {
                    ConsoleKeyboardShortcutsSectionContent()
                }

                // 8. Collapsible: DeX Input Method (IME)
                val imeSummary = if (dexLockedImeId.isNotBlank()) {
                    DexImeCatalog.fallbackLabelForImeId(dexLockedImeId).substringBefore(" (").take(10)
                } else {
                    DexImeCatalog.displayModeTitle(dexImeDisplayMode)
                }
                OpalCollapsibleSectionCard(
                    title = stringResource(R.string.display_ime_title),
                    subtitle = stringResource(R.string.display_ime_sub),
                    sectionKey = Keys.DEX_IME,
                    controller = navController,
                    summaryText = imeSummary,
                    summaryAccent = if (dexLockedImeId.isNotBlank()) {
                        OpalPalette.AccentEmerald
                    } else {
                        OpalPalette.AccentBlue
                    },
                    defaultExpanded = false,
                ) {
                    ConsoleDexImeSectionContent()
                }
            }
        }
    }
}

internal fun formatCompactResolutionBadge(width: Int, height: Int, hz: Int): String {
    val label = when {
        (width == 3840 && height == 2160) || (width == 2160 && height == 3840) -> "4K"
        (width == 2560 && height == 1440) || (width == 1440 && height == 2560) -> "2K"
        (width == 1920 && height == 1080) || (width == 1080 && height == 1920) -> "1080p"
        (width == 1280 && height == 720) || (width == 720 && height == 1280) -> "720p"
        width > 0 && height > 0 -> "${width}×${height}"
        else -> "自适应"
    }
    return if (hz > 0) "$label · ${hz}Hz" else label
}
