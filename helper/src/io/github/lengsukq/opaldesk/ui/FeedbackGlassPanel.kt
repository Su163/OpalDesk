package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Shared feedback layout using the existing portal, material, and rounded component shapes. */
@Composable
internal fun FeedbackGlassPanel(
    modalKey: String,
    paneTitle: String,
    dismissible: Boolean,
    onDismissRequest: () -> Unit,
    header: @Composable ColumnScope.() -> Unit,
    actions: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    OpalPortalDialog(modalKey, dismissible, onDismissRequest) {
        Box(Modifier.fillMaxSize().background(OpalPalette.ScrimColor)) {
            // Keep the scrim intercepting outside input while the report is submitting, but do
            // not expose an unlabeled screen-reader action or let outside taps dismiss a busy form.
            Box(Modifier.matchParentSize().clearAndSetSemantics {}
                .clickable(indication = null, interactionSource = remember { MutableInteractionSource() },
                    onClick = { if (dismissible) onDismissRequest() }))
            BoxWithConstraints(
                Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                val whole = FeedbackDetailPolicy.scrollWholePanel(maxHeight.value, LocalDensity.current.fontScale)
                val panelScroll = rememberScrollState()
                val bodyScroll = rememberScrollState()
                val panelPadding = if (whole) 14.dp else 22.dp
                Column(
                    Modifier.widthIn(max = 460.dp).fillMaxWidth().heightIn(max = maxHeight)
                        .liquidGlassSurface(OpalShapes.card, fill = OpalPalette.LiquidPopoverFill,
                            rim = OpalPalette.LiquidGlassRim, elevation = 28.dp)
                        // A hit inside the panel must not reach the scrim sibling. Observe without
                        // consuming events: child text selection, long-press links and scrolling
                        // remain entirely under the existing controls' pointer handlers.
                        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                        .then(if (whole) Modifier.desktopVerticalScroll(panelScroll) else Modifier)
                        .semantics { this.paneTitle = paneTitle }
                        .padding(panelPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    header()
                    Column(
                        Modifier.fillMaxWidth()
                            .then(if (whole) Modifier else Modifier.weight(1f, fill = false).desktopVerticalScroll(bodyScroll)),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        content = content,
                    )
                    actions()
                }
            }
        }
    }
}
