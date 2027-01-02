package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.external.CustomResolutionSpec
import io.github.lengsukq.opaldesk.prefs.LocalCanvasResolutionPrefs
import io.github.lengsukq.opaldesk.prefs.WorkspaceProfileConfig

/** Same entry in console and desktop settings. Physical EDID and refresh controls do not apply here. */
@Composable
internal fun LocalCanvasResolutionSection(slot: WorkspaceProfileConfig, revision: Long) {
    if (!slot.isLocalOnlySlot) return
    val ctx = LocalContext.current
    val spec = slot.localCanvasResolution
    var width by remember(revision, spec) { mutableStateOf(spec?.width?.toString().orEmpty()) }
    var height by remember(revision, spec) { mutableStateOf(spec?.height?.toString().orEmpty()) }
    var error by remember(revision, spec) { mutableIntStateOf(0) }
    fun save(choice: CustomResolutionSpec?) {
        error = if (runCatching { LocalCanvasResolutionPrefs.save(ctx, revision, choice) }.getOrDefault(false)) 0
            else R.string.local_canvas_save_failed
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OpalText(packStringResource(R.string.local_canvas_title), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        OpalText(packStringResource(R.string.local_canvas_explain), fontSize = 12.sp, color = OpalPalette.TextSecondary)
        OpalStatusBadge(label = spec?.shortResolutionText ?: packStringResource(R.string.local_canvas_native),
            color = if (spec == null) OpalPalette.TextSecondary else OpalPalette.AccentCyan)
        Row(Modifier.fillMaxWidth().desktopHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            OpalButton(label = packStringResource(R.string.local_canvas_native), filled = spec == null, compact = true,
                onClick = { save(null) })
            for (choice in listOf(CustomResolutionSpec(1920, 1200), CustomResolutionSpec(1920, 1080),
                    CustomResolutionSpec(1280, 720))) {
                OpalButton(label = choice.shortResolutionText, compact = true, filled = choice == spec, onClick = { save(choice) })
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                OpalText(packStringResource(R.string.res_width_label), fontSize = 11.sp, color = OpalPalette.TextSecondary)
                OpalTextInput(value = width, onValueChange = { width = it.filter(Char::isDigit).take(4); error = 0 },
                    placeholder = "1920", modifier = Modifier.fillMaxWidth())
            }
            Column(Modifier.weight(1f)) {
                OpalText(packStringResource(R.string.res_height_label), fontSize = 11.sp, color = OpalPalette.TextSecondary)
                OpalTextInput(value = height, onValueChange = { height = it.filter(Char::isDigit).take(4); error = 0 },
                    placeholder = "1200", modifier = Modifier.fillMaxWidth())
            }
        }
        if (error != 0) OpalText(packStringResource(error), color = OpalPalette.AccentDanger, fontSize = 12.sp)
        OpalButton(label = packStringResource(R.string.local_canvas_apply), compact = true, filled = true, onClick = {
            val choice = LocalCanvasResolutionPrefs.parse(width.toIntOrNull() ?: 0, height.toIntOrNull() ?: 0)
            if (choice == null) error = R.string.local_canvas_invalid else save(choice)
        })
    }
}
