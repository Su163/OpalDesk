package io.github.lengsukq.opaldesk.prefs

import io.github.lengsukq.opaldesk.compositor.PaneTabCodec
import io.github.lengsukq.opaldesk.compositor.PaneTabEntry
import io.github.lengsukq.opaldesk.compositor.PaneTabGroup
import io.github.lengsukq.opaldesk.compositor.PaneTabSlot
import io.github.lengsukq.opaldesk.compositor.PaneTabState
import io.github.lengsukq.opaldesk.compositor.WorkspaceSnapshotPolicy
import io.github.lengsukq.opaldesk.compositor.requestSwitch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspacePaneTabsTest {
    private fun entry(pkg: String, slot: Int = 0) =
        requireNotNull(PaneTabEntry.of(pkg, geometryInstanceSlot = slot, activityClass = ".Main"))

    private fun snapshot(tabs: PaneTabState): WorkspaceSnapshot {
        val windows = listOf("a", "b", "c", "r").map { name ->
            SavedLayoutWindow("org.test.$name", activityClass = ".Main")
        }
        return requireNotNull(WorkspaceSnapshot(
            mode = WorkspaceLaunchMode.MULTITASK,
            windows = windows,
            preset = "TWIN",
            paneTabs = PaneTabCodec.encodeValue(tabs),
        ).checked())
    }

    @Test fun paneTabsRoundTripKeepsGroupsOrderSelectionAndUnloadedTabs() {
        val a = entry("org.test.a")
        val b = entry("org.test.b")
        val c = entry("org.test.c")
        val tabs = PaneTabState(
            primary = PaneTabGroup(listOf(a, b), a.key),
            secondary = PaneTabGroup(listOf(c), c.key),
        ).requestSwitch(PaneTabSlot.PRIMARY, b.key).state
        val original = snapshot(tabs)

        val state = WorkspaceMemoryState(
            records = mapOf(WorkspaceMemoryKey(0, WorkspaceLaunchMode.MULTITASK) to
                WorkspaceMemoryEntry(WorkspaceMemoryPolicy.CONTINUE, original)),
        )
        val decoded = requireNotNull(WorkspaceMemoryCodec.decode(WorkspaceMemoryCodec.encode(state)))
        val restored = requireNotNull(decoded.entry(0, WorkspaceLaunchMode.MULTITASK).snapshot)
        assertEquals(original, restored)
        val decodedTabs = PaneTabCodec.decode("{\"paneTabs\":${restored.paneTabs}}")
        assertEquals(listOf(a.key, b.key), decodedTabs?.primary?.tabs?.map { it.key })
        assertEquals(a.key, decodedTabs?.primary?.selectedKey)
        assertNull(decodedTabs?.pendingSwitch)
    }

    @Test fun restoreRequestsOnlySelectedGroupedPagesAndKeepsR1PreviewRule() {
        val a = entry("org.test.a")
        val b = entry("org.test.b")
        val c = entry("org.test.c")
        val r = entry("org.test.r")
        val tabs = PaneTabState(
            primary = PaneTabGroup(listOf(a, b), a.key),
            secondary = PaneTabGroup(listOf(c), c.key),
            previewRail = listOf(r),
        )
        val requested = WorkspaceSnapshotPolicy.requests(snapshot(tabs)).map { it.pkg }.toSet()
        assertEquals(setOf("org.test.a", "org.test.c", "org.test.r"), requested)
        assertTrue("org.test.b" !in requested)
    }

    @Test fun oldSnapshotWithoutPaneTabsStillLoadsAndDropsMalformedOptionalDataOnly() {
        val old = requireNotNull(WorkspaceSnapshot(
            mode = WorkspaceLaunchMode.MULTITASK,
            windows = listOf(SavedLayoutWindow("org.test.a")),
            preset = "GRID4",
        ).checked())
        assertNull(old.paneTabs)
        val malformed = old.copy(paneTabs = "not-object").checked()
        assertNotNull(malformed)
        assertNull(malformed?.paneTabs)
        assertTrue(WorkspaceSnapshotPolicy.requests(old).isNotEmpty())
    }
}
