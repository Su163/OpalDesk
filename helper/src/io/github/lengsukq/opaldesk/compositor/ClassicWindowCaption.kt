package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.bar.BarComponentId
import io.github.lengsukq.opaldesk.bar.BarLayoutRenderer
import io.github.lengsukq.opaldesk.ui.*

/** Host-owned and virtual-display windows share visuals and layout, not action dispatch. */
internal data class CaptionControls(
    val close: () -> Unit, val minimize: () -> Unit, val fill: () -> Unit,
    val back: () -> Unit, val dpi: (() -> Unit)? = null,
)

@Composable
internal fun ClassicWindowCaption(
    height: Dp, scale: WindowBarScale, background: Color, drag: Modifier,
    content: @Composable () -> Unit,
) {
    val divider = OpalPalette.DividerColor
    Box(
        Modifier.fillMaxWidth().height(height).desktopTitleBarFilm(background).drawWithContent {
            drawContent()
            val stroke = .75.dp.toPx()
            val y = size.height - stroke / 2
            drawLine(divider, Offset(0f, y), Offset(size.width, y), stroke)
        }.then(drag).padding(horizontal = scale.drawingDp(WindowHeaderPolicy.HORIZONTAL_PADDING_DP)),
        contentAlignment = Alignment.CenterStart,
    ) {
        WithWindowBarScale(scale, height, content)
    }
}

@Composable
internal fun ClassicWindowCaptionItems(
    plan: WindowHeaderLayoutPlan, title: String, focused: Boolean, filled: Boolean,
    controls: CaptionControls, onMore: (Offset) -> Unit, icon: @Composable () -> Unit,
    titleSuffix: @Composable () -> Unit = {},
) {
    BarLayoutRenderer(plan.layout, scrollable = false, limitSideWidth = false) { id ->
        when (id) {
            BarComponentId.CLOSE -> MacTrafficLightButton(TrafficLightType.CLOSE, focused, onClick = controls.close)
            BarComponentId.MINIMIZE -> MacTrafficLightButton(TrafficLightType.MINIMIZE, focused, onClick = controls.minimize)
            BarComponentId.FULLSCREEN -> MacTrafficLightButton(TrafficLightType.FULLSCREEN, focused, filled, onClick = controls.fill)
            BarComponentId.BACK -> HeaderSubtleIconButton(ChromeGlyph.BACK, focused, controls.back)
            BarComponentId.ICON -> icon()
            BarComponentId.TITLE -> Row(Modifier.widthIn(max = plan.titleWidthDp.dp), verticalAlignment = Alignment.CenterVertically) {
                OpalText(title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
                    color = if (focused) OpalPalette.TextPrimary else OpalPalette.TextSecondary, maxLines = 1)
                titleSuffix()
            }
            BarComponentId.DPI -> controls.dpi?.let { HeaderDpiButton(focused, it) }
            BarComponentId.MORE -> HeaderMoreButton(focused, onMore)
        }
    }
}
