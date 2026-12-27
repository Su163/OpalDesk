package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.*
import org.junit.Test

class CanvasShortcutRoutesTest {
    @Test fun onlyInputRootClaimsChordAndReleasedModifiersStillConsumeUp() {
        val routes = CanvasShortcutRoutes<Any>()
        val first = Any()
        val second = Any()
        var a = 0
        var b = 0
        routes.install(first) { a++; true }
        routes.install(second) { b++; true }
        assertTrue(routes.event(first, 1, 12, true, false, true))
        assertTrue(routes.event(first, 1, 12, true, true, true))
        assertFalse(routes.event(second, 1, 12, false, false, false))
        assertTrue(routes.event(first, 1, 12, false, false, false))
        assertEquals(1, a)
        assertEquals(0, b)
    }

    @Test fun overlayCanDeclineAndOldDisposeCannotRemoveReplacement() {
        val routes = CanvasShortcutRoutes<Any>()
        val root = Any()
        val declined: (Int) -> Boolean = { false }
        routes.install(root, declined)
        assertFalse(routes.event(root, 2, 3, true, false, true))
        val current: (Int) -> Boolean = { true }
        routes.install(root, current)
        routes.remove(root, declined)
        assertTrue(routes.event(root, 2, 3, true, false, true))
        routes.remove(root, current)
        assertTrue(routes.event(root, 2, 3, false, false, false))
        assertFalse(routes.event(root, 2, 3, true, false, true))
    }
}
