package io.github.lengsukq.opaldesk.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.WindowChromeSizes
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyle
import io.github.lengsukq.opaldesk.ui.*
import kotlin.math.roundToInt

@Composable
internal fun WindowChromeSizeEditor(style: WindowChromeStyle, onSaveFailed: () -> Unit) {
    val ctx = LocalContext.current
    val state by ProfileConfigStore.stateFlow.collectAsState()
    val slot = state.activeSlotId
    val revision = state.loadRevision
    val saved = state.workingConfig.appearance.chromeSizes.height(style)
    val range = WindowChromeSizes.range(style)
    val defaultDp = WindowChromeSizes.defaults.height(style)
    key(slot, revision, style, saved) {
        var preview by remember { mutableStateOf<Int?>(null) }
        val height = preview ?: saved
        val scale = WindowBarScale.forHeight(style, height)
        val title = packStringResource(R.string.window_chrome_size)
        fun commit(heightDp: Int) {
            if (heightDp == saved) return
            val ok = ProfileConfigStore.updateSlotAppearance(ctx, slot, revision, false, {
                (ProfileConfigStore.workingConfig.windowChromeStyle ?: WindowChromeStyle.STANDARD) == style
            }) { it.copy(chromeSizes = it.chromeSizes.withHeight(style, heightDp)) }
            if (!ok) onSaveFailed()
        }
        Row(Modifier.fillMaxWidth().settingSearchHighlight(SettingId.WINDOW_BAR_HEIGHT), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                OpalText(packStringResource(R.string.window_chrome_size_value, scale.percent), fontSize = 13.sp)
                OpalText(packStringResource(R.string.slot_bars_current, slot + 1, state.workingConfig.name),
                    fontSize = 11.sp, color = OpalPalette.TextSecondary)
            }
            OpalButton(packStringResource(R.string.window_chrome_reset_size), enabled = saved != defaultDp,
                onClick = { commit(defaultDp) }, compact = true, filled = false)
        }
        WindowBarSizePreview(style, height, scale)
        OpalGlassSlider(value = saved.toFloat(), valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = title; stateDescription = "${scale.percent}%" },
            onDraft = { preview = it?.roundToInt() }, onCommit = { commit(it.roundToInt()) })
    }
}

@Composable
private fun WindowBarSizePreview(style: WindowChromeStyle, heightDp: Int, scale: WindowBarScale) {
    val shape = RoundedCornerShape(10.dp)
    val maxHeight = WindowChromeSizes.range(WindowChromeStyle.STANDARD).last
    // Reserve a fixed footprint: the slider must not move away from the finger during preview.
    Box(Modifier.fillMaxWidth().height((maxHeight + 12).dp).clip(shape)
        .background(OpalPalette.WindowCanvasBg).border(1.dp, OpalPalette.BorderSubtle, shape)) {
        Box(Modifier.fillMaxWidth().height(heightDp.dp).background(OpalPalette.GlassHeaderFocused)) {
            if (style == WindowChromeStyle.MINIMAL) {
                Box(Modifier.align(Alignment.Center).size(scale.gripWidth, scale.gripThickness).background(OpalPalette.TextSecondary, CircleShape))
            } else {
                WithWindowBarScale(scale, heightDp.dp) {
                    Row(Modifier.align(Alignment.CenterStart).padding(horizontal = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        for (type in WindowTrafficLightPolicy.ORDERED_TYPES) {
                            Box(Modifier.size(windowBarHitSize(22.dp)), contentAlignment = Alignment.Center) {
                                WindowTrafficLightFace(type, focused = true)
                            }
                        }
                        OpalText(packStringResource(R.string.window_chrome_preview_window), fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
    }
}
