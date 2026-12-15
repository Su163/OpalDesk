package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.StageModeConfig
import io.github.lengsukq.opaldesk.prefs.StageRailPosition
import kotlin.math.floor
import org.junit.Assert.*
import org.junit.Test

class StageRailTileLayoutTest {
    private fun plan(width: Int = 411, height: Int = 914, edge: StageRailPosition = StageRailPosition.TOP) =
        StageRailPlan.resolve(width, height, 1f, width < 600, StageModeConfig(railPosition = edge), 0f, 0f, 0f, 0f)

    @Test fun portraitPhoneFitsMoreFullPreviewsWithoutShrinkingTheSwipeBand() {
        val rail = plan()
        val tile = StageRailTileLayout.resolve(rail, listOf(.72f))
        val viewport = 411f - 12f - 12f - 48f - 1f - 8f
        fun count(width: Float, gap: Float) = floor((viewport + gap) / (width + gap)).toInt()
        assertEquals(3, count(rail.widthDp - 12f, 4f))
        assertEquals(6, count(tile.widthDp, StageRailTileLayout.GAP_DP))
        assertEquals(48f, tile.widthDp, .001f)
        assertEquals(26f, tile.captionDp, .001f)
        assertEquals(.72f, tile.previewWidthDp / tile.previewHeightDp, .001f)
    }

    @Test fun mixedPortraitLandscapeAndStackWidthsAdaptToTheirScreenshots() {
        val rail = plan(1920, 1080, StageRailPosition.BOTTOM)
        val portrait = StageRailTileLayout.resolve(rail, listOf(.52f))
        val landscape = StageRailTileLayout.resolve(rail, listOf(1.9f))
        val pair = StageRailTileLayout.resolve(rail, listOf(.6f, .7f))
        val stack = StageRailTileLayout.resolve(rail, listOf(1.6f, .8f, 1.5f, .7f))
        assertTrue(portrait.widthDp < pair.widthDp && pair.widthDp < landscape.widthDp)
        assertEquals(1.9f, landscape.previewWidthDp / landscape.previewHeightDp, .001f)
        assertEquals(2, stack.stackHeights.size)
        assertEquals(1.6f, stack.primaryWeight / stack.previewHeightDp, .001f)
        assertEquals(stack.previewHeightDp - StageRailTileLayout.GAP_DP,
            stack.stackWeight * stack.stackHeights.sum(), .001f)
    }

    @Test fun tinyPaneTabletAndSideRailsKeepBoundedHitAreasAndStableFallbacks() {
        for ((w, h) in listOf(100 to 58, 411 to 914, 900 to 600, 1600 to 1080)) {
            for (edge in StageRailPosition.entries) {
                val rail = plan(w, h, edge)
                for (ratios in listOf(emptyList(), listOf(Float.NaN), listOf(-1f), listOf(.02f), listOf(50f, .5f, .6f))) {
                    val tile = StageRailTileLayout.resolve(rail, ratios)
                    assertTrue(tile.widthDp in 48f..rail.widthDp)
                    assertTrue(tile.captionDp >= 24f)
                    assertTrue(tile.previewWidthDp > 0f && tile.previewWidthDp <= tile.widthDp)
                    assertTrue(tile.previewHeightDp > 0f && tile.previewHeightDp + tile.captionDp <= tile.heightDp)
                    if (!rail.horizontal) assertEquals((rail.widthDp - 12f).coerceAtLeast(48f), tile.widthDp, .001f)
                }
            }
        }
    }
}
