package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.ui.*

@Composable
internal fun MultitaskPresetPreviewPanel(
    title: String, preview: MultitaskPresetPreview, compact: Boolean, onApply: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().clip(OpalShapes.control)
        .background(OpalPalette.WindowCanvasBg)
        .border(0.6.dp, OpalPalette.BorderHairline, OpalShapes.control).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        OpalText(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        MultitaskDiagram(preview.plan, Modifier.fillMaxWidth().height(if (compact) 56.dp else 100.dp), OpalPalette.AccentBlue, keepAspect = true)
        OpalText(multitaskPreviewSummary(preview), fontSize = 12.sp, color = OpalPalette.TextSecondary)
        if (preview.isExample || preview.adapted) OpalText(
            stringResource(if (preview.isExample) R.string.multitask_preview_example else R.string.multitask_preview_adapted),
            fontSize = 12.sp, color = OpalPalette.TextSecondary,
        )
        val accent = OpalPalette.AccentBlue.copy(alpha = 1f)
        val labelColor = if (accent.luminance() > .179f) Color.Black else Color.White
        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(OpalShapes.control).background(accent)
            .clickable(role = Role.Button, onClick = onApply).padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center) {
            OpalText(stringResource(R.string.multitask_preview_apply), color = labelColor,
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun multitaskPreviewSummary(preview: MultitaskPresetPreview): String {
    if (preview.isExample) return stringResource(R.string.multitask_preview_slots, preview.plan.mainCapacity, preview.plan.railCapacity)
    val description = stringResource(R.string.multitask_preview_visible, preview.visibleMains, preview.visiblePreviews)
    return when {
        preview.plan.pages > 1 -> stringResource(R.string.multitask_preview_pages, description, preview.plan.pages)
        preview.hiddenWindows > 0 -> stringResource(R.string.multitask_preview_more, description, preview.hiddenWindows)
        else -> description
    }
}
