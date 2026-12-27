package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import io.github.lengsukq.opaldesk.protocol.WindowRect

/**
 * During a divider drag the real window's draw matrix follows the preview frame. No layout,
 * daemon size, input owner, or TextureView is replaced until the single release commit.
 */
internal fun Modifier.stageLinkedPreview(frame: WindowRect, preview: WindowRect?): Modifier {
    if (preview == null || preview == frame || frame.width <= 0 || frame.height <= 0) return this
    return graphicsLayer {
        transformOrigin = TransformOrigin(.5f, .5f)
        scaleX = preview.width.coerceAtLeast(1).toFloat() / frame.width
        scaleY = preview.height.coerceAtLeast(1).toFloat() / frame.height
        translationX = (preview.left + preview.width * .5f) - (frame.left + frame.width * .5f)
        translationY = (preview.top + preview.height * .5f) - (frame.top + frame.height * .5f)
    }
}
