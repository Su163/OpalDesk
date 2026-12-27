package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.SavedCanvasTile
import io.github.lengsukq.opaldesk.prefs.SavedCanvasWorkspace
import io.github.lengsukq.opaldesk.prefs.SavedLayoutWindow
import io.github.lengsukq.opaldesk.prefs.SavedStageWorkspace
import io.github.lengsukq.opaldesk.prefs.StageWorkspaceCodec
import io.github.lengsukq.opaldesk.prefs.WorkspaceSnapshot
import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class CanvasNativeFrameHostTest {
    private val window = CompositorWindow(16, "pkg", "Main", "A",
        BridgeProtocol.WinState.LIVE, BridgeProtocol.Presentation.FLOATING,
        WindowRect(44, 36, 944, 696), 900, 620, 160, 9, 34, 10, true, 0, false,
        displayUniqueId = "private:9", canvasFrame = false, canvasResizeAllowed = true)
    private val tile = CanvasTile("pkg", 100f, 130f, 900f, 480f, freeSize = true)

    private fun commands(w: CompositorWindow = window, t: CanvasTile = tile, active: Boolean = true,
        frozen: Set<String> = emptySet()) = canvasFrameCommands(
        CompositorScene(canvasWidth = 1200, canvasHeight = 900, windows = listOf(w)),
        active, mapOf(t.key to t), frozen, 0)

    @Test fun visualSizeAloneControlsTheNativeViewNotLocationOrFocus() {
        val request = commands().single()
        assertEquals(810, request.area!!.width)
        assertEquals(432, request.area.height)
        assertEquals(request, commands(window.copy(focused = false, title = "Updated"), tile.copy(centerX = 7300f)).single())
        val wider = commands(t = tile.copy(width = 1100f)).single().area!!
        assertEquals(990, wider.width)
        assertEquals(432, wider.height)
        val taller = commands(t = tile.copy(height = 600f)).single().area!!
        assertEquals(810, taller.width)
        assertEquals(540, taller.height)
    }

    @Test fun preserveRatioWithinTheNativeFloorAndCeilingOrFailClosed() {
        val compact = canvasNativeArea(tile.copy(width = 260f, height = 400f), 700, 520, 20)!!
        assertEquals(260, compact.width)
        assertEquals(400, compact.height)
        assertTrue(compact.top >= 20 && compact.bottom <= 520)
        val cap = canvasNativeArea(tile.copy(width = 2800f, height = 1600f), 1500, 500, 20)!!
        assertEquals(480, cap.height)
        assertTrue(abs(cap.width / cap.height.toFloat() - 1.75f) < .005f)
        assertNull(canvasNativeArea(tile.copy(width = 1400f, height = 20f), 800, 600, 20))
        assertNull(canvasNativeArea(tile, 259, 1500, 0))
        assertNull(canvasNativeArea(tile, 1000, 400, 150))
        assertNull(canvasNativeArea(tile.copy(width = Float.NaN), 1000, 800, 0))
    }

    @Test fun onlyAMarkedCommittedResizeCanRequestAnEligibleLiveSurface() {
        assertTrue(commands(t = tile.copy(freeSize = false)).isEmpty())
        listOf(window.copy(canvasFrame = null), window.copy(canvasResizeAllowed = false),
            window.copy(taskVerified = false), window.copy(taskId = 0), window.copy(displayId = 0), window.copy(displayUniqueId = ""),
            window.copy(renderResolutionPinned = true), window.copy(appOrientationDirection = 1),
            window.copy(orientationBaseFrame = window.frame), window.copy(stageFrame = true),
            window.copy(multitaskFrame = true), window.copy(state = BridgeProtocol.WinState.HIBERNATED)
        ).forEach { assertTrue(commands(it).isEmpty()) }
    }

    @Test fun acknowledgmentsDoNotTriggerAdditionalNativeResize() {
        val expected = commands().single().area!!
        val owned = window.copy(canvasFrame = true, frame = expected, contentWidth = expected.width, contentHeight = expected.height)
        assertTrue(commands(owned).isEmpty())
        val aligned = owned.copy(frame = expected.copy(right = expected.right - 1))
        assertTrue(commands(aligned).isEmpty())
        assertEquals(expected, commands(owned.copy(frame = window.frame)).single().area)
        assertNotEquals(commands().single(), commands(window.copy(taskId = 58)).single())
        assertNotEquals(commands().single(), commands(window.copy(displayUniqueId = "other")).single())
    }

    @Test fun rejectedFitsKeepSourceAspectAndDoNotRepeatForFocusCameraOrDuplicateSnapshots() {
        val command = commands().single()
        val b = requireNotNull(command.area)
        // Actual A remains occupied if B was refused; a paper B rectangle is not an acknowledgement.
        assertEquals(command, commands(window.copy(canvasFrame = true, frame = b)).single())
        val doubled = window.copy(canvasFrame = true, frame = b, contentWidth = b.width * 2, contentHeight = b.height * 2)
        assertTrue(commands(doubled).isEmpty())
        val ledger = CanvasFrameAttempts()
        assertEquals(listOf(command), ledger.pending(commands()))
        ledger.finish(command)
        assertTrue(ledger.pending(commands(window.copy(title = "changed", focused = false), tile.copy(centerX = -70f))).isEmpty())
        assertTrue(ledger.pending(commands()).isEmpty())
        val fresh = commands(t = tile.copy(height = tile.height + 90f))
        assertEquals(fresh, ledger.pending(fresh))
        val restore = commands(window.copy(canvasFrame = true), active = false)
        assertEquals(restore, ledger.pending(restore))
        ledger.finish(restore.single())
        assertTrue(ledger.pending(restore).isEmpty())
        assertTrue(ledger.pending(emptyList()).isEmpty())
        assertEquals(restore, ledger.pending(restore)) // Different ownership epoch, not a periodic retry.
    }

    @Test fun releaseOnlyOurMarkerAndDoNotReflowTheSourceUnderAnEditor() {
        val frozen = setOf(tile.key)
        val owned = window.copy(canvasFrame = true)
        assertTrue(commands(frozen = frozen).isEmpty())
        assertTrue(commands(owned, frozen = frozen).isEmpty())
        assertTrue(commands(active = false).isEmpty())
        assertNull(commands(owned, active = false, frozen = frozen).single().area)
        assertNull(commands(owned.copy(renderResolutionPinned = true), frozen = frozen).single().area)
        val full = owned.copy(presentation = BridgeProtocol.Presentation.FULLSCREEN)
        assertTrue(commands(full).isEmpty())
        assertNull(commands(full, active = false).single().area)
    }

    @Test fun acceptsOnlyTheCommittedCanvasOwnerForReprojection() {
        val desktop = window.copy(surfaceGeneration = 8L)
        val wide = desktop.copy(canvasFrame = true, contentWidth = 588, contentHeight = 848)
        val short = wide.copy(contentHeight = 758)
        assertTrue(SurfaceFitOwner.CANVAS.changed(desktop, wide))
        assertTrue(SurfaceFitOwner.CANVAS.changed(wide, short))
        assertTrue(SurfaceFitOwner.RETURN_FROM_CANVAS.changed(short, desktop))
        assertTrue(MultitaskSurfaceRefreshPolicy.sameCommittedFit(short, short, SurfaceFitOwner.CANVAS))
        assertFalse(MultitaskSurfaceRefreshPolicy.sameCommittedFit(short, wide, SurfaceFitOwner.CANVAS))
        assertFalse(SurfaceFitOwner.CANVAS.changed(wide, wide.copy(title = "same rectangle")))
        assertFalse(SurfaceFitOwner.RETURN_FROM_CANVAS.changed(desktop, desktop.copy(contentHeight = 530)))
        assertFalse(SurfaceFitOwner.CANVAS.changed(wide, desktop))
        assertFalse(SurfaceFitOwner.MULTITASK.changed(wide, short))
        listOf(short.copy(surfaceGeneration = 7), short.copy(taskId = 42), short.copy(displayUniqueId = "other"),
            short.copy(canvasFrame = null), short.copy(stageParked = true), short.copy(renderResolutionPinned = true),
            short.copy(taskVerified = false), short.copy(multitaskFrame = true), short.copy(state = BridgeProtocol.WinState.HIBERNATED),
        ).forEach { assertFalse(SurfaceFitOwner.CANVAS.changed(wide, it)) }
    }

    @Test fun onlyMatchingFreeSizedInstanceUsesTheDaemonDesktopBaseOnColdStart() {
        val entry = SavedLayoutWindow("pkg", presentation = BridgeProtocol.Presentation.SNAP_LEFT)
        val saved = SavedCanvasTile(entry.geometryMemoryKey, 320f, 440f, 300f, 850f, freeSize = true)
        fun snapshot(tile: SavedCanvasTile) = WorkspaceSnapshot(WorkspaceLaunchMode.CANVAS,
            windows = listOf(entry), canvas = SavedCanvasWorkspace(tiles = listOf(tile)))
        assertTrue(usesDesktopReplayBase(snapshot(saved), entry))
        assertFalse(DAEMON_DESKTOP_BASE.isEmpty)
        assertEquals(1, DAEMON_DESKTOP_BASE.width)
        assertEquals(1, DAEMON_DESKTOP_BASE.height)
        assertFalse(usesDesktopReplayBase(snapshot(saved.copy(freeSize = false)), entry))
        assertFalse(usesDesktopReplayBase(snapshot(saved), entry.copy(geometryInstanceSlot = 2)))
        assertFalse(usesDesktopReplayBase(snapshot(saved), entry.copy(userId = 10)))
        assertFalse(usesDesktopReplayBase(null, entry))
    }

    @Test fun savingAFreeCanvasToAnotherSlotPreservesThatSlotsStageLayout() {
        val source = SavedStageWorkspace(enabled = true)
        val target = SavedStageWorkspace(enabled = false)
        assertSame(target, StageWorkspaceCodec.forSlotSave(WorkspaceLaunchMode.CANVAS, false, source, target, true))
        assertNull(StageWorkspaceCodec.forSlotSave(WorkspaceLaunchMode.CANVAS, false, source, null, true))
        assertEquals(source, StageWorkspaceCodec.forSlotSave(WorkspaceLaunchMode.STAGE, false, source, target, true))
        assertEquals(source, StageWorkspaceCodec.forSlotSave(null, false, source, target, true))
    }

    @Test fun orphanedNativeCanvasMayNotBeCapturedAsDesktopOrMultitask() {
        val scene = CompositorScene(windows = listOf(window.copy(canvasFrame = true)))
        assertFalse(WorkspaceSnapshotPolicy.stable(scene, WorkspaceLaunchMode.DESKTOP))
        assertFalse(WorkspaceSnapshotPolicy.stable(scene, WorkspaceLaunchMode.MULTITASK))
        assertTrue(WorkspaceSnapshotPolicy.stable(scene, WorkspaceLaunchMode.CANVAS))
        assertEquals(WorkspaceLaunchMode.CANVAS, WorkspaceSnapshotPolicy.reattachMode(scene, WorkspaceLaunchMode.DESKTOP, false))
    }
}
