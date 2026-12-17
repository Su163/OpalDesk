package io.github.lengsukq.opaldesk.prefs

import org.junit.Assert.assertEquals
import org.junit.Test

class SoftwareCursorScaleTest {
    @Test
    fun defaultAndPersistedPresetsKeepExactValues() {
        assertEquals(1f, MousePointerConfig().softwareCursorScale)
        SoftwareCursorScale.choices.forEach { size ->
            val original = MousePointerConfig(precision = true, nativeSpeed = 2f, gain = 3f, acceleration = true)
            val resized = original.copy(softwareCursorScale = size).normalized()
            assertEquals(size, resized.softwareCursorScale)
            assertEquals(original, resized.copy(softwareCursorScale = 1f))
        }
    }

    @Test
    fun rejectsNonFiniteAndBoundsOrQuantizesUnexpectedSizes() {
        listOf(Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY).forEach {
            assertEquals(1f, SoftwareCursorScale.normalize(it))
        }
        assertEquals(.75f, SoftwareCursorScale.normalize(-10f))
        assertEquals(2f, SoftwareCursorScale.normalize(10f))
        assertEquals(1.5f, SoftwareCursorScale.normalize(1.48f))
    }

    @Test
    fun drawnGamepadHotspotDoesNotMoveWhenArtworkScales() {
        val hotspot = 1.75f
        SoftwareCursorScale.choices.forEach { scale ->
            assertEquals(hotspot, hotspot * scale + SoftwareCursorScale.artworkOffset(hotspot, scale), .0001f)
        }
    }
}
