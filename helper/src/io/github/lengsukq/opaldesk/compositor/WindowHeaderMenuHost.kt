package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.zIndex

/** Only host chrome is measured. The application Surface and its touch geometry are not moved or resized. */
@Composable
internal fun WindowHeaderMenuHost(
    request: WindowHeaderMenuRequest,
    canvasWidth: Int,
    canvasHeight: Int,
    topBarDp: Float,
    isCurrent: () -> Boolean,
    onDismiss: () -> Unit,
) {
    if (canvasWidth <= 0 || canvasHeight <= 0) return
    key(request) {
        val invocation = remember { WindowMenuInvocation(request) }
        Box(Modifier.fillMaxSize().zIndex(10_051f).pointerInput(request) { detectTapGestures { onDismiss() } })
        Layout(
            modifier = Modifier.fillMaxSize().zIndex(10_052f),
            content = { WindowHeaderMenu(request) { index -> invocation.activate(index, isCurrent, onDismiss) } },
        ) { items, constraints ->
            val w = minOf(canvasWidth, constraints.maxWidth)
            val h = minOf(canvasHeight, constraints.maxHeight)
            if (w <= 0 || h <= 0) {
                layout(constraints.maxWidth, constraints.maxHeight) {}
            } else {
                val viewport = WindowMenuViewport(w, h, density, topBarDp, fontScale)
                val panel = items.single().measure(Constraints(
                    minWidth = viewport.menuWidth, maxWidth = viewport.menuWidth, maxHeight = viewport.heightLimit,
                ))
                val anchor = viewport.position(request.anchor, panel.height)
                layout(constraints.maxWidth, constraints.maxHeight) { panel.place(anchor.x, anchor.y) }
            }
        }
    }
}
