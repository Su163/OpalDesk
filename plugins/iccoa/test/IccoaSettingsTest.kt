package io.github.lengsukq.opaldesk.extensions.iccoa

import org.junit.Assert.*
import org.junit.Test

class IccoaSettingsTest {
    @Test fun fullRegisteredSettingsConstructAndAcceptTheirDefaults() {
        val options = IccoaExtensionImpl().settings().options.associateBy { it.id }
        assertTrue(options.size <= 16)
        assertTrue(options.values.filter { it.isValue }.all { it.accepts(it.defaultValue) })
        assertTrue(options.getValue(RESOLUTION_WIDTH).accepts("2560"))
        assertTrue(options.getValue(RESOLUTION_WIDTH).accepts("4096"))
        assertTrue(options.getValue(RESOLUTION_HEIGHT).accepts("1184"))
        assertTrue(options.getValue(RESOLUTION_DPI).accepts("219"))
        assertFalse(options.getValue(RESOLUTION_DPI).accepts("9999"))
        assertTrue(options.getValue(RESOLUTION_MODE).accepts("smooth"))
        val touchBasis = options.getValue("touch_basis")
        assertTrue(listOf("auto","declared","video").all(touchBasis::accepts))
        assertFalse(touchBasis.accepts("guess"))
    }
}
