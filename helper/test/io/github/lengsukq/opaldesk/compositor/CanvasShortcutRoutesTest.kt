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

    private class BackFixture {
        val root = Any()
        val routes = CanvasShortcutRoutes<Any>()
        var open = true
        var dismissals = 0
        val backKey = 4

        init {
            routes.install(root, {
                if (!open) false else {
                    dismissals++
                    open = false
                    true
                }
            }, { open })
        }

        fun down(device: Int = 1, time: Long = 20L, repeat: Boolean = false, owner: Any = root) =
            routes.backKey(owner, device, time, backKey, true, repeat, false)
        fun up(canceled: Boolean = false, device: Int = 1, time: Long = 20L, owner: Any = root) =
            routes.backKey(owner, device, time, backKey, false, false, canceled)
        fun system(owner: Any = root) = routes.systemBack(owner, backKey)
    }

    @Test fun predictiveBackKeepsOwnerUntilSystemCommitAndConsumesCanceledTail() {
        val f = BackFixture()
        assertTrue(f.down())
        assertTrue(f.open)
        assertTrue(f.down(repeat = true))
        assertEquals(0, f.dismissals)
        assertTrue(f.system())
        assertFalse(f.open)
        assertTrue(f.up(canceled = true))
        assertEquals(1, f.dismissals)
        // A legitimate later Back is not swallowed by the previous modal.
        assertFalse(f.down(time = 21L))
        assertFalse(f.system())
        assertFalse(f.up(time = 21L))
    }

    @Test fun legacyBackCommitsOnlyOnUncanceledUp() {
        val f = BackFixture()
        assertTrue(f.down())
        assertTrue(f.open)
        assertTrue(f.up(canceled = true))
        assertEquals(0, f.dismissals)
        assertTrue(f.down(time = 21L))
        assertTrue(f.up(time = 21L))
        assertEquals(1, f.dismissals)
        assertFalse(f.down(time = 22L))
        assertFalse(f.up(time = 22L))
    }

    @Test fun gestureWithoutKeyStreamDismissesOnlyItsOwnRootAndNormalBackRemainsAvailable() {
        val f = BackFixture()
        assertFalse(f.system(Any()))
        assertTrue(f.open)
        assertTrue(f.system())
        assertEquals(1, f.dismissals)
        assertFalse(f.system())
        f.open = true
        assertTrue(f.system())
        assertEquals(2, f.dismissals)
    }

    @Test fun concurrentDevicesAndUnrelatedUpsCannotRepeatDismissalOrStealPendingBack() {
        val f = BackFixture()
        assertTrue(f.down())
        assertTrue(f.down(2, 21L))
        assertFalse(f.up(device = 3))
        assertFalse(f.up(device = 2))
        assertFalse(f.up(owner = Any()))
        assertTrue(f.system())
        assertTrue(f.up(canceled = true))
        // A new modal opened by an independent action must not be dismissed by the older second UP.
        f.open = true
        assertTrue(f.up(device = 2, time = 21L))
        assertTrue(f.open)
        assertEquals(1, f.dismissals)
        assertTrue(f.down(time = 22L))
        assertTrue(f.system())
        assertTrue(f.up(canceled = true, time = 22L))
        assertEquals(2, f.dismissals)
    }

    @Test fun escapeRetainsImmediateActionAndOwnedUp() {
        val f = BackFixture()
        val escape = 111
        assertTrue(f.routes.event(f.root, 1, escape, true, false, true))
        assertEquals(1, f.dismissals)
        assertFalse(f.open)
        assertTrue(f.routes.event(f.root, 1, escape, false, false, true))
        assertFalse(f.system())
    }

    @Test fun disposedModalStillConsumesItsClaimButDoesNotBlockFreshBack() {
        val root = Any()
        val routes = CanvasShortcutRoutes<Any>()
        val action: (Int) -> Boolean = { error("Disposed handler must not run") }
        routes.install(root, action) { true }
        assertTrue(routes.backKey(root, 1, 20L, 4, true, false, false))
        routes.remove(root, action)
        assertTrue(routes.systemBack(root, 4))
        assertTrue(routes.backKey(root, 1, 20L, 4, false, false, true))
        assertFalse(routes.systemBack(root, 4))
        assertFalse(routes.backKey(root, 1, 22L, 4, true, false, false))
    }
    @Test fun repeatedSystemCallbackBeforeCanceledUpCannotReachApp() {
        val routes = CanvasShortcutRoutes<Any>()
        val root = Any()
        var open = true
        var count = 0
        routes.install(root, { open = false; count++; true }, { open })
        assertTrue(routes.backKey(root, 1, 100L, 4, true, false, false))
        assertTrue(routes.systemBack(root, 4))
        assertTrue(routes.systemBack(root, 4))
        assertTrue(routes.backKey(root, 1, 100L, 4, false, false, true))
        assertEquals(1, count)
        assertFalse(routes.systemBack(root, 4))
    }

    @Test fun simultaneousRootOwnedBackCallbacksAreConsumedUntilBothTailsDrain() {
        val routes = CanvasShortcutRoutes<Any>()
        val root = Any()
        var open = true
        var count = 0
        routes.install(root, { open = false; count++; true }, { open })
        assertTrue(routes.backKey(root, 1, 100L, 4, true, false, false))
        assertTrue(routes.backKey(root, 2, 101L, 4, true, false, false))
        assertTrue(routes.systemBack(root, 4))
        assertTrue(routes.systemBack(root, 4))
        assertTrue(routes.backKey(root, 1, 100L, 4, false, false, true))
        assertTrue(routes.backKey(root, 2, 101L, 4, false, false, true))
        assertEquals(1, count)
        assertFalse(routes.systemBack(root, 4))
    }
}
