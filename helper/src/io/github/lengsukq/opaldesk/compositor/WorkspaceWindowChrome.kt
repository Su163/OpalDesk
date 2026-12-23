package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.prefs.WindowChromeSizes
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyle
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.protocol.CompositorScene

import io.github.lengsukq.opaldesk.ui.WindowBarScale
import kotlin.math.roundToInt

internal val LocalWorkspaceWindowChrome = staticCompositionLocalOf { WorkspaceWindowChrome() }

internal data class WorkspaceWindowChrome(val minimal: Boolean = false, val compactHeightPx: Int = 0) {
    fun contentScale(density: Density): WindowBarScale {
        if (compactHeightPx <= 0) return WindowBarScale.Default // Older daemons never acknowledged a custom size.
        val style = if (minimal) WindowChromeStyle.MINIMAL else WindowChromeStyle.STANDARD
        return WindowBarScale.forHeight(style, (compactHeightPx / density.density).roundToInt())
    }

    fun captionPx(density: Density): Int =
        compactHeightPx.takeIf { it > 0 } ?: with(density) { CompositorGeometry.HEADER_HEIGHT_DP.dp.roundToPx() }
}

internal fun supportsMinimalWindowChrome(mode: WorkspaceMode, hasStageArea: Boolean): Boolean =
    mode == WorkspaceMode.DESKTOP || (mode == WorkspaceMode.STAGE && hasStageArea)

internal fun windowChromeRequestPx(
    style: WindowChromeStyle?, allowed: Boolean, density: Density,
    sizes: WindowChromeSizes = WindowChromeSizes.defaults, maxHeaderPx: Int = Int.MAX_VALUE,
): Int {
    val effective = style ?: WindowChromeStyle.STANDARD
    val height = sizes.height(effective)
    if (!allowed || (effective == WindowChromeStyle.STANDARD && height == WindowChromeSizes.defaults.classicDp)) return 0
    return with(density) { height.dp.roundToPx().coerceAtMost(maxHeaderPx) }
}

internal fun workspaceWindowChrome(
    allowed: Boolean, requestedMinimal: Boolean, scene: CompositorScene, rendererGeneration: Long?,
): WorkspaceWindowChrome {
    if (!allowed) return WorkspaceWindowChrome()
    // An older daemon can still render R6's full-height minimal bar. Use the slimmer hit geometry
    // only with the matching owner acknowledgement, carried alongside the new app buffer specs.
    val acceptedHeight = scene.compactHeaderPx.takeIf {
        rendererGeneration != null && rendererGeneration > 0 && rendererGeneration == scene.chromeRendererGeneration
    } ?: return WorkspaceWindowChrome(minimal = requestedMinimal)
    return WorkspaceWindowChrome(minimal = requestedMinimal, compactHeightPx = acceptedHeight)
}
