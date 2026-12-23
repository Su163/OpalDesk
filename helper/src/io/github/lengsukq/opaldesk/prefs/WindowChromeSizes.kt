package io.github.lengsukq.opaldesk.prefs

import io.github.lengsukq.opaldesk.input.WindowCaptionSizing as Caption

/** Logical heights survive changes of external screen, resolution and desktop UI scale. */
data class WindowChromeSizes(
    val classicDp: Int = Caption.CLASSIC_DEFAULT_DP,
    val minimalDp: Int = Caption.MINIMAL_DEFAULT_DP,
) {
    fun height(style: WindowChromeStyle): Int = if (style == WindowChromeStyle.MINIMAL) minimalDp else classicDp

    fun withHeight(style: WindowChromeStyle, heightDp: Int): WindowChromeSizes {
        val bounded = heightDp.coerceIn(range(style))
        return if (style == WindowChromeStyle.MINIMAL) copy(minimalDp = bounded) else copy(classicDp = bounded)
    }

    companion object {
        val defaults = WindowChromeSizes()

        fun range(style: WindowChromeStyle): IntRange = if (style == WindowChromeStyle.MINIMAL)
            Caption.MINIMAL_MIN_DP..Caption.MINIMAL_MAX_DP else Caption.CLASSIC_MIN_DP..Caption.CLASSIC_MAX_DP

        internal fun fromSaved(classic: Int, minimal: Int) = WindowChromeSizes(
            classic.takeIf { it in range(WindowChromeStyle.STANDARD) } ?: defaults.classicDp,
            minimal.takeIf { it in range(WindowChromeStyle.MINIMAL) } ?: defaults.minimalDp,
        )
    }
}
