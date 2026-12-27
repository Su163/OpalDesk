package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalShapes
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.desktopMenuGlass
import io.github.lengsukq.opaldesk.ui.desktopMotionClick
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource

@Composable
internal fun CanvasCropControls(
    topInsetDp: Float,
    bottomInsetDp: Float,
    leftInsetDp: Float,
    rightInsetDp: Float,
    ratio: Float,
    snap: Boolean,
    onRatio: (Float) -> Unit,
    onSnap: () -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(
        start = (leftInsetDp + 8f).dp, end = (rightInsetDp + 8f).dp,
        top = (topInsetDp + 6f).dp, bottom = (bottomInsetDp + 6f).dp,
    )) {
        val cancel = stringResource(R.string.canvas_crop_cancel)
        val done = stringResource(R.string.canvas_crop_done)
        val showHint = maxHeight >= 370.dp && maxWidth >= 320.dp
        val panel = Modifier.widthIn(max = 480.dp).fillMaxWidth()
            .desktopMenuGlass(OpalShapes.compact, 5.dp, overWindow = true)
        if (maxHeight <= 240.dp) {
            // One fixed row. Only the presets scroll; exit and confirm are always reachable.
            Row(Modifier.align(Alignment.BottomCenter).then(panel).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                CropButton(cancel, onCancel)
                CropPresets(Modifier.weight(1f), ratio, snap, onRatio, onSnap)
                CropButton(done, onDone, accent = true)
            }
        } else {
            Row(Modifier.align(Alignment.TopCenter).then(panel).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                CropButton(cancel, onCancel)
                OpalText(stringResource(R.string.canvas_crop_title),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                CropButton(done, onDone, accent = true)
            }
            Column(Modifier.align(Alignment.BottomCenter).then(panel).padding(horizontal = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (showHint) {
                    OpalText(stringResource(R.string.canvas_crop_hint),
                        Modifier.padding(horizontal = 5.dp, vertical = 4.dp),
                        color = OpalPalette.TextSecondary, fontSize = 12.sp, maxLines = 2)
                }
                CropPresets(Modifier.fillMaxWidth(), ratio, snap, onRatio, onSnap)
            }
        }
    }
}

@Composable
private fun CropPresets(
    modifier: Modifier, ratio: Float, snap: Boolean, onRatio: (Float) -> Unit, onSnap: () -> Unit,
) {
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        CropButton(stringResource(R.string.canvas_crop_free), { onRatio(0f) }, checked = ratio == 0f)
        CropButton("16:9", { onRatio(16f / 9f) }, checked = ratio == 16f / 9f)
        CropButton("4:3", { onRatio(4f / 3f) }, checked = ratio == 4f / 3f)
        CropButton("1:1", { onRatio(1f) }, checked = ratio == 1f)
        val snapLabel = stringResource(if (snap) R.string.canvas_crop_snap_on else R.string.canvas_crop_snap_off)
        CropButton(snapLabel, onSnap, checked = snap)
    }
}

@Composable
private fun CropButton(
    label: String, onClick: () -> Unit, checked: Boolean? = null, accent: Boolean = false,
) {
    val active = accent || checked == true
    Box(Modifier.widthIn(min = 44.dp).heightIn(min = 44.dp).clip(OpalShapes.compact)
        .background(if (active) OpalPalette.AccentCyan.copy(alpha = .17f) else Color.Transparent)
        .desktopMotionClick(onClick = onClick)
        .semantics {
            role = Role.Button
            if (checked != null) this.selected = checked
        }
        .padding(horizontal = 8.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        OpalText(label, color = if (active) OpalPalette.TextPrimary else OpalPalette.TextSecondary,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, fontSize = 13.sp, maxLines = 1)
    }
}
