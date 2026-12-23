package io.github.lengsukq.opaldesk.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.prefs.WindowChromeSizes
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyle
import kotlin.math.roundToInt

/** Sizes are stored as logical caption heights, not percentages, for compatibility with existing slots. */
@JvmInline
internal value class WindowBarScale private constructor(val factor: Float) {
    val percent: Int get() = (100f * factor).roundToInt()

    // In locally scaled coordinates: shrink artwork, not the original clickable bounds.
    fun hitUnits(base: Float): Float = base / factor.coerceAtMost(1f)
    fun drawingDp(base: Float): Dp = (base * factor).dp

    // Compose's automatic hit expansion must not reach below the caption into the app's first input row.
    fun localTouchBounds(screenMinimum: DpSize, captionHeight: Dp): DpSize =
        DpSize(screenMinimum.width / factor, minOf(screenMinimum.height, captionHeight) / factor)

    val gripWidth get() = drawingDp(48f)
    val gripThickness get() = drawingDp(4f)
    val gripHitWidth get() = (112f * factor.coerceAtLeast(1f)).dp

    companion object {
        val Default = WindowBarScale(1f)
        fun forHeight(style: WindowChromeStyle, heightDp: Int) = WindowBarScale(
            heightDp.coerceIn(WindowChromeSizes.range(style)).toFloat() / WindowChromeSizes.defaults.height(style),
        )
    }
}

private val LocalWindowBarScale = staticCompositionLocalOf { WindowBarScale.Default }

@Composable
internal fun windowBarHitSize(base: Dp): Dp = LocalWindowBarScale.current.hitUnits(base.value).dp

/** Only the contents of the caption use this density. App buffers, pointer coordinates and menus stay in screen space. */
@Composable
internal fun WithWindowBarScale(scale: WindowBarScale, captionHeight: Dp, content: @Composable () -> Unit) {
    val outer = LocalDensity.current
    val density = remember(outer, scale) {
        if (scale == WindowBarScale.Default) outer else Density(outer.density * scale.factor, outer.fontScale)
    }
    val originalView = LocalViewConfiguration.current
    val view = remember(originalView, scale, captionHeight) {
        object : ViewConfiguration by originalView {
            override val minimumTouchTargetSize = scale.localTouchBounds(originalView.minimumTouchTargetSize, captionHeight)
        }
    }
    CompositionLocalProvider(LocalDensity provides density, LocalViewConfiguration provides view,
        LocalWindowBarScale provides scale, content = content)
}
