package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.SavedLayoutWindow
import io.github.lengsukq.opaldesk.protocol.AppProfileKey
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Shared builders for the pane-tab model tests. */
internal fun tabEntry(
    pkg: String,
    userId: Int = 0,
    profileType: String = "",
    shortcutId: String = "",
    geometryInstanceSlot: Int = 0,
    activityClass: String = "",
): PaneTabEntry = requireNotNull(
    PaneTabEntry.of(pkg, userId, profileType, shortcutId, geometryInstanceSlot, activityClass),
) { "invalid test entry: $pkg" }

internal fun testWindow(
    windowId: Int,
    pkg: String,
    userId: Int = 0,
    geometryInstanceSlot: Int = 0,
    shortcutId: String = "",
    profileType: String = "",
    activityClass: String = "",
    taskId: Int = windowId * 10,
    displayId: Int = windowId * 10 + 1,
    focused: Boolean = false,
): CompositorWindow = CompositorWindow(
    windowId = windowId,
    pkg = pkg,
    activityClass = activityClass,
    title = pkg,
    state = BridgeProtocol.WinState.LIVE,
    presentation = BridgeProtocol.Presentation.FLOATING,
    frame = WindowRect(0, 0, 800, 600),
    contentWidth = 800,
    contentHeight = 600,
    contentDpi = 240,
    displayId = displayId,
    taskId = taskId,
    zOrder = 3,
    focused = focused,
    snapshotVersion = 0L,
    hasSnapshot = false,
    userId = userId,
    profileType = profileType,
    displayUniqueId = "panel-$displayId",
    geometryInstanceSlot = geometryInstanceSlot,
    shortcutId = shortcutId,
)

class PaneTabIdentityTest {

    @Test
    fun keyMatchesSavedGeometryMemoryKeyWhenThereIsNoShortcut() {
        for (userId in listOf(0, 10, 999)) {
            for (slot in listOf(0, 1, 9999)) {
                val saved = SavedLayoutWindow(pkg = "com.example.report", userId = userId, geometryInstanceSlot = slot)
                val entry = tabEntry("com.example.report", userId = userId, geometryInstanceSlot = slot)
                assertEquals(saved.geometryMemoryKey, entry.key)
            }
        }
    }

    @Test
    fun keyMatchesRuntimeWorkspacePolicyKeyIncludingShortcuts() {
        val windows = listOf(
            testWindow(1, "com.example.report"),
            testWindow(2, "com.example.report", geometryInstanceSlot = 3),
            testWindow(3, "com.example.report", userId = 10, geometryInstanceSlot = 2),
            testWindow(4, "com.example.report", shortcutId = "pin-1"),
            testWindow(5, "com.example.report", shortcutId = "pin-1", geometryInstanceSlot = 4),
            testWindow(6, "com.example.report", userId = 999, shortcutId = "pinned \"quote\"", geometryInstanceSlot = 1),
        )
        for (window in windows) {
            val entry = requireNotNull(PaneTabEntry.from(window))
            assertEquals(WorkspaceSnapshotPolicy.key(window), entry.key)
            assertEquals(entry.key, window.paneTabKey())
            assertEquals(window.windowId, entry.windowIn(listOf(window))?.windowId)
        }
    }

    @Test
    fun shortcutIsPartOfTheKeyAndNeverCollidesWithThePlainWindow() {
        val plain = tabEntry("com.example.chat")
        val pinned = tabEntry("com.example.chat", shortcutId = "shortcut-42")
        val other = tabEntry("com.example.chat", shortcutId = "shortcut-43")
        assertNotEquals(plain.key, pinned.key)
        assertNotEquals(pinned.key, other.key)
        assertEquals("com.example.chat", plain.key)
        assertEquals(AppProfileKey.format("com.example.chat", 0, "shortcut-42"), pinned.key)
        assertEquals(plain.key, tabEntry("com.example.chat").key)
        assertEquals(
            AppProfileKey.format("com.example.chat", 0, "shortcut-42") + "#w3",
            tabEntry("com.example.chat", shortcutId = "shortcut-42", geometryInstanceSlot = 3).key,
        )
    }

    @Test
    fun fromWindowKeepsLaunchMetadataAndDropsRuntimeIds() {
        val first = testWindow(
            windowId = 11, pkg = "com.example.notes", userId = 10, profileType = "WORK",
            shortcutId = "pin", geometryInstanceSlot = 2, activityClass = "com.example.notes.MainActivity",
        )
        val recreated = testWindow(
            windowId = 99, pkg = "com.example.notes", userId = 10, profileType = "work",
            shortcutId = "pin", geometryInstanceSlot = 2, activityClass = "com.example.notes.MainActivity",
            taskId = 555, displayId = 777, focused = true,
        )
        val entry = requireNotNull(PaneTabEntry.from(first))
        assertEquals(entry, PaneTabEntry.from(recreated))
        assertEquals("work", entry.profileType)
        assertEquals("pin", entry.shortcutId)
        assertEquals("com.example.notes.MainActivity", entry.activityClass)
        assertEquals(10, entry.userId)
        assertEquals(2, entry.geometryInstanceSlot)
        assertNotEquals(first.windowId, recreated.windowId)
        assertTrue(entry.matches(first))
        assertTrue(entry.matches(recreated))
    }

    @Test
    fun profileTypeIsNormalizedByExistingPolicy() {
        assertEquals("work", tabEntry("com.example.app", userId = 10, profileType = "WORK").profileType)
        assertEquals("clone", tabEntry("com.example.app", userId = 999).profileType)
        assertEquals(AppProfileKey.PROFILE_PRIMARY, tabEntry("com.example.app", userId = 0, profileType = "work").profileType)
        assertEquals("private", tabEntry("com.example.app", userId = 12, profileType = "private").profileType)
        assertEquals("profile", tabEntry("com.example.app", userId = 33, profileType = "mystery").profileType)
    }

    @Test
    fun invalidIdentitiesAreRejected() {
        assertNull(PaneTabEntry.of(""))
        assertNull(PaneTabEntry.of("   "))
        assertNull(PaneTabEntry.of("com..bad"))
        assertNull(PaneTabEntry.of("com.example bad"))
        assertNull(PaneTabEntry.of("a".repeat(256)))
        assertNull(PaneTabEntry.of("com.example.app", userId = -1))
        assertNull(PaneTabEntry.of("com.example.app", geometryInstanceSlot = -1))
        assertNull(PaneTabEntry.of("com.example.app", geometryInstanceSlot = 10000))
        assertNull(PaneTabEntry.of("com.example.app", shortcutId = "bad\nid"))
        assertNull(PaneTabEntry.of("com.example.app", shortcutId = "s".repeat(513)))
        assertNull(PaneTabEntry.of("com.example.app", activityClass = "bad class"))
        assertNull(PaneTabEntry.of("com.example.app", activityClass = "a".repeat(513)))

        assertNotNull(PaneTabEntry.of("a"))
        assertNotNull(PaneTabEntry.of("com.example.app_2", activityClass = "com.example.app_2.Main\$Inner"))
        assertNotNull(PaneTabEntry.of("com.example.app", shortcutId = "s".repeat(512)))
        assertEquals("com.example.app", PaneTabEntry.of("  com.example.app  ")?.pkg)
    }

    @Test
    fun canonicalEntryNormalizesProfileAndWhitespace() {
        val raw = PaneTabEntry(pkg = "  com.example.app  ", userId = 10, profileType = "WORK")
        assertFalse(raw.isValid)
        val canonical = raw.canonical()
        assertTrue(canonical.isValid)
        assertEquals("com.example.app", canonical.pkg)
        assertEquals("work", canonical.profileType)
        assertEquals(canonical, PaneTabEntry.of("com.example.app", userId = 10, profileType = "work"))
    }

    @Test
    fun fromSavedWindowUsesExistingPersistedFields() {
        val saved = SavedLayoutWindow(
            pkg = "com.example.book", activityClass = "com.example.book.Reader",
            userId = 999, geometryInstanceSlot = 7,
        )
        val entry = requireNotNull(PaneTabEntry.from(saved))
        assertEquals("com.example.book", entry.pkg)
        assertEquals(999, entry.userId)
        assertEquals("clone", entry.profileType)
        assertEquals("", entry.shortcutId)
        assertEquals(7, entry.geometryInstanceSlot)
        assertEquals("com.example.book.Reader", entry.activityClass)
        assertEquals(saved.geometryMemoryKey, entry.key)
        assertTrue(entry.matches(testWindow(1, "com.example.book", userId = 999, geometryInstanceSlot = 7)))
    }

    @Test
    fun toSavedWindowKeepsCallerGeometryAndRefreshesIdentityFields() {
        val template = SavedLayoutWindow(
            pkg = "old.app", activityClass = "old.Cls",
            leftRatio = 0.11f, topRatio = 0.22f, rightRatio = 0.66f, bottomRatio = 0.77f,
            presentation = BridgeProtocol.Presentation.SNAP_LEFT, minimized = true, zOrder = 4,
            userId = 1, geometryInstanceSlot = 5, independentTask = true, hibernated = true,
        )
        val entry = tabEntry(
            "com.example.notes", userId = 10, profileType = "work", shortcutId = "pin",
            geometryInstanceSlot = 3, activityClass = "com.example.notes.Main",
        )
        val saved = entry.toSavedWindow(template)
        assertEquals("com.example.notes", saved.pkg)
        assertEquals("com.example.notes.Main", saved.activityClass)
        assertEquals(10, saved.userId)
        assertEquals(3, saved.geometryInstanceSlot)
        assertEquals(template.leftRatio, saved.leftRatio, 0f)
        assertEquals(template.topRatio, saved.topRatio, 0f)
        assertEquals(template.rightRatio, saved.rightRatio, 0f)
        assertEquals(template.bottomRatio, saved.bottomRatio, 0f)
        assertEquals(BridgeProtocol.Presentation.SNAP_LEFT, saved.presentation)
        assertTrue(saved.minimized)
        assertTrue(saved.independentTask)
        assertTrue(saved.hibernated)
        assertEquals(4, saved.zOrder)
    }

    @Test
    fun toSavedWindowWithoutTemplateUsesSavedDefaultsAndRoundTripsWhenNoShortcut() {
        val entry = tabEntry("com.example.notes", userId = 2, geometryInstanceSlot = 4)
        val saved = entry.toSavedWindow()
        assertEquals("com.example.notes", saved.pkg)
        assertEquals(2, saved.userId)
        assertEquals(4, saved.geometryInstanceSlot)
        val back = requireNotNull(PaneTabEntry.from(saved))
        assertEquals(entry, back)
        assertEquals(entry.key, back.key)
    }

    @Test
    fun matchingUsesPackageUserShortcutAndInstanceSlot() {
        val base = tabEntry("com.example.chat", userId = 10, shortcutId = "pin-1", geometryInstanceSlot = 2)
        assertTrue(
            base.matches(
                testWindow(1, "com.example.chat", userId = 10, shortcutId = "pin-1", geometryInstanceSlot = 2, profileType = "work"),
            ),
        )
        assertFalse(base.matches(testWindow(2, "com.example.chat", userId = 10, shortcutId = "", geometryInstanceSlot = 2)))
        assertFalse(base.matches(testWindow(3, "com.example.chat", userId = 11, shortcutId = "pin-1", geometryInstanceSlot = 2)))
        assertFalse(base.matches(testWindow(4, "com.example.chat", userId = 10, shortcutId = "pin-1", geometryInstanceSlot = 3)))
        assertFalse(base.matches(testWindow(5, "com.example.other", userId = 10, shortcutId = "pin-1", geometryInstanceSlot = 2)))
    }

    @Test
    fun windowInReturnsTheSingleMatchAndRefusesAmbiguousIdentity() {
        val entry = tabEntry("com.example.chat")
        val live = testWindow(10, "com.example.chat")
        val otherInstance = testWindow(11, "com.example.chat", geometryInstanceSlot = 1)
        val duplicateIdentity = testWindow(12, "com.example.chat", taskId = 777, displayId = 888)

        assertEquals(live.windowId, entry.windowIn(listOf(otherInstance, live))?.windowId)
        assertNull(entry.windowIn(listOf(otherInstance)))
        assertNull(entry.windowIn(listOf(live, duplicateIdentity)))
    }
}
