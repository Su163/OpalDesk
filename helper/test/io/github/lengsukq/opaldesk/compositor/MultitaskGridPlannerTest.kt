package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.protocol.*
import org.junit.Assert.*
import org.junit.Test

class MultitaskGridPlannerTest {
    private fun grid(
        spec: MultitaskGrid? = null, w: Int = 2560, h: Int = 1600, d: Float = 2f,
        count: Int = 12, page: Int = 0, preset: MultitaskPreset = MultitaskPreset.TWIN,
    ) = MultitaskLayoutPolicy.plan(w, h, d, 28f, (1..count).toList(), page, preset, custom = spec)!!

    private fun scene(focus: Int, ids: List<Int> = (1..12).toList()): CompositorScene = CompositorScene(
        windows = ids.map { i -> CompositorWindow(i, "example.pkg$i", "Main", "Test",
            BridgeProtocol.WinState.LIVE, BridgeProtocol.Presentation.FLOATING,
            WindowRect(0, 0, 900, 1300), 900, 1300, 320, i, i, i, i == focus, 0L, false,
            multitaskFrame = false, taskVerified = true) })

    @Test fun mixedMainAndPreviewSlotsKeepIndependentOrientationAndSafeHitTargets() {
        val base = MultitaskGrid(1, 2, 2, 2, MultitaskRailEdge.RIGHT)
        val mixed = base.withOrientation(true, 0, MultitaskSlotOrientation.PORTRAIT)
            .withOrientation(true, 1, MultitaskSlotOrientation.LANDSCAPE)
            .withOrientation(false, 0, MultitaskSlotOrientation.LANDSCAPE)
            .withOrientation(false, 1, MultitaskSlotOrientation.PORTRAIT)
            .withOrientation(false, 2, MultitaskSlotOrientation.FOLLOW_APP)
        val old = grid(base, count = 6)
        val layout = MultitaskLayoutPolicy.plan(2560, 1600, 2f, 28f, (1..6).toList(), 0,
            MultitaskPreset.TWIN, custom = mixed, appAspects = mapOf(5 to (1200 to 800)))!!
        val cards = layout.slots
        assertTrue(cards.getValue(1).height > cards.getValue(1).width)
        assertTrue(cards.getValue(2).width > cards.getValue(2).height)
        assertTrue(cards.getValue(3).width > cards.getValue(3).height)
        assertTrue(cards.getValue(4).height > cards.getValue(4).width)
        assertTrue(cards.getValue(5).width > cards.getValue(5).height)
        assertTrue(StageVacancyPolicy.disjoint(cards.values))
        assertEquals(old.slots.getValue(6), cards.getValue(6))
        for ((id, card) in cards) {
            val raw = old.slots.getValue(id)
            assertTrue(card.left >= raw.left && card.top >= raw.top && card.right <= raw.right && card.bottom <= raw.bottom)
            assertEquals(id, layout.launchTarget(Offset((card.left+card.right)/2f, (card.top+card.bottom)/2f)))
        }
        val blank = old.slots.getValue(2)
        val fitted = cards.getValue(2)
        if (fitted.top > blank.top) assertNull(layout.launchTarget(Offset((blank.left+blank.right)/2f, blank.top + 1f)))
        for (frame in layout.nativeSlotFrames.values) {
            assertTrue(frame.left >= 0 && frame.top >= layout.toolbar.bottom && frame.right <= 2560 && frame.bottom <= 1600)
        }
        val fit = multitaskFitTargets(scene(1, (1..6).toList()).copy(maxVdCount = 6, softVdBudget = 6), layout, 88)
        assertTrue(fit.first { it.id == 1 }.area.height > fit.first { it.id == 1 }.area.width)
        assertTrue(fit.first { it.id == 2 }.area.width > fit.first { it.id == 2 }.area.height)
        assertEquals(layout.nativeSlotFrames[3], fit.first { it.id == 3 }.area)
    }

    @Test fun mixedLayoutNeverTreatsVisibleCardAsEmptyFutureRailButLegacyOverlayRemains() {
        val base = MultitaskGrid(1, 2, 2, 2, MultitaskRailEdge.RIGHT)
        val original = grid(base, count = 1)
        val legacyTarget = requireNotNull(original.newAppRail)
        assertEquals(MultitaskLayout.NEW_RAIL_TARGET, original.launchTarget(Offset(
            (legacyTarget.left + legacyTarget.right) / 2f, (legacyTarget.top + legacyTarget.bottom) / 2f)))
        val mixed = base.withOrientation(true, 0, MultitaskSlotOrientation.PORTRAIT)
        val oriented = grid(mixed, count = 1)
        val visible = oriented.slots.getValue(1)
        val center = Offset((visible.left + visible.right) / 2f, (visible.top + visible.bottom) / 2f)
        assertEquals(1, oriented.copy(newAppRail = visible).launchTarget(center))
        oriented.newAppRail?.let { area ->
            assertTrue(StageVacancyPolicy.disjoint(listOf(area, visible)))
            assertEquals(MultitaskLayout.NEW_RAIL_TARGET, oriented.launchTarget(
                Offset((area.left + area.right) / 2f, (area.top + area.bottom) / 2f)))
        }
        // When the primary fills its cell, an explicit context action can still launch a preview.
        val full = base.copy(mainColumns = 1).withOrientation(false, 0, MultitaskSlotOrientation.LANDSCAPE)
        val one = grid(full, count = 1)
        assertNull(one.newAppRail)
        val explicit = requireNotNull(one.previewTarget(null))
        assertEquals(MultitaskLayout.NEW_RAIL_TARGET, explicit)
        assertTrue(one.allowsLaunchTarget(explicit))
        assertTrue(one.isRailDestination(explicit))
        assertEquals(listOf(1, 8), MultitaskLayoutPolicy.insertLaunchedApp(one.order, 8, explicit, one.mainCapacity))
        assertFalse(one.allowsLaunchTarget(999))
        assertFalse(oriented.copy(newAppRail = null).allowsLaunchTarget(MultitaskLayout.NEW_RAIL_TARGET))
    }

    @Test fun orientationFollowsSlotsAcrossPagesSwapsAndLegacyGeometryIsUnchanged() {
        val base = MultitaskGrid(1, 2, 2, 2, MultitaskRailEdge.RIGHT)
        val original = grid(base, count = 10)
        assertEquals(original.slots, grid(MultitaskGrid.fromKey(base.key()), count = 10).slots)
        val mixed = base.withOrientation(false, 0, MultitaskSlotOrientation.PORTRAIT)
            .withOrientation(false, 1, MultitaskSlotOrientation.LANDSCAPE)
        val first = grid(mixed, count = 10, page = 0)
        val next = grid(mixed, count = 10, page = 1)
        assertTrue(first.slots.getValue(3).height > first.slots.getValue(3).width)
        assertTrue(next.slots.getValue(7).height > next.slots.getValue(7).width)
        val reordered = MultitaskLayoutPolicy.plan(2560, 1600, 2f, 28f, listOf(1, 2, 4, 3, 5, 6),
            0, MultitaskPreset.TWIN, custom = mixed)!!
        assertTrue(reordered.slots.getValue(4).height > reordered.slots.getValue(4).width)
        assertTrue(reordered.slots.getValue(3).width > reordered.slots.getValue(3).height)
    }

    @Test fun explicitNativeAspectFitsDaemonLimitEvenOnVeryWideCanvas() {
        val bounds = WindowRect(0, 0, 8000, 5000)
        val capped = nativeOrientedMultitaskSlot(WindowRect(100, 100, 7780, 4900), bounds)
        assertEquals(4096, capped.width)
        assertEquals(2560, capped.height)
        val tiny = nativeOrientedMultitaskSlot(WindowRect(0, 0, 120, 75), bounds)
        assertEquals(416, tiny.width)
        assertEquals(260, tiny.height)
        val unsupported = nativeOrientedMultitaskSlot(WindowRect(0, 0, 8000, 100), bounds)
        assertTrue(unsupported.width <= 4096)
        assertTrue(unsupported.height < MultitaskGridPlanner.MAIN_MIN_PX)
        val mixed = grid(MultitaskGrid().withOrientation(true, 0, MultitaskSlotOrientation.LANDSCAPE))
        val legal = mixed.nativeSlotFrames.getValue(1)
        assertEquals(legal, multitaskReplayFrame(mixed, 1))
        val invalid = mixed.copy(nativeSlotFrames = mapOf(1 to unsupported))
        val fallback = multitaskReplayFrame(invalid, 1)
        assertTrue(fallback.width in 260..4096 && fallback.height in 260..4096)
        assertNotEquals(unsupported, fallback)
    }

    @Test fun followAppUsesCurrentAppRequestAndPreFitSourceWithoutResizeFeedback() {
        val app = scene(1).windows.first()
        val before = WindowRect(0, 0, 900, 1300)
        val resized = WindowRect(0, 0, 1600, 1000)
        val original = MultitaskOriginal(MultitaskFit(app.windowId, app.appKey, resized, 12),
            before, app.presentation)
        val current = app.copy(frame = resized, contentWidth = 1600, contentHeight = 1000, multitaskFrame = true)
        assertEquals(900 to 1300, multitaskAppAspect(current, original, 12))
        assertNull(multitaskAppAspect(current, original, 13))
        assertNull(multitaskAppAspect(current, original.copy(hasDesktopFrame = false), 12))
        assertEquals(900 to 1300, multitaskAppAspect(app, null, 12))
        assertEquals(16 to 10, multitaskAppAspect(current.copy(appOrientationDirection = 2), original, 12))
        assertEquals(9 to 16, multitaskAppAspect(current.copy(appOrientationDirection = 1), original, 12))
        assertEquals(1600 to 1000, multitaskAppAspect(current.copy(renderResolutionPinned = true), original, 12))
    }

    @Test fun compactToolbarReclaimsHeightWithoutMovingOutsideWorkspaceAndRestoresExactLayout() {
        val args = listOf(1, 2, 3, 4)
        val shown = MultitaskLayoutPolicy.plan(2560, 1600, 2f, 28f, args, 0, MultitaskPreset.TWIN)!!
        val hidden = MultitaskLayoutPolicy.plan(2560, 1600, 2f, 28f, args, 0, MultitaskPreset.TWIN, toolbarHidden = true)!!
        assertTrue(hidden.toolbarHidden)
        assertTrue(hidden.toolbar.height < shown.toolbar.height)
        assertTrue(hidden.slots.values.all { it.top >= hidden.toolbar.bottom })
        assertEquals(shown, MultitaskLayoutPolicy.plan(2560, 1600, 2f, 28f, args, 0, MultitaskPreset.TWIN, toolbarHidden = false))
    }

    @Test fun tabletTwinUsesTwoColumnsAndTenSlotsWithoutChangingMainAspectOrPaging() {
        val plan = grid()
        assertEquals(1, plan.pages)
        assertEquals(10, plan.railCapacity)
        assertEquals(listOf(1, 2), plan.mainIds)
        val previews = plan.slots.filterKeys { !plan.isMain(it) }.values
        assertEquals(2, previews.map { it.left }.distinct().size)
        assertEquals(5, previews.map { it.top }.distinct().size)
        for (r in previews) {
            val (w, h) = MultitaskLayoutPolicy.contentFit(plan.main.width, plan.main.height, r.width, r.height)
            assertTrue(r.width - w <= 2 && r.height - h <= 2)
        }
    }

    @Test fun eightSlotsPageOnlyWhenNecessaryAndLeavingOnePaneDoesNotLeaveBlankCards() {
        val spec = MultitaskGrid(railRows = 4)
        val first = grid(spec)
        val last = grid(spec, page = 10)
        assertEquals(8, first.railCapacity)
        assertEquals(2, first.pages)
        assertEquals(1, last.page)
        assertEquals(listOf(1, 2, 11, 12), last.slots.keys.toList())
        assertEquals(first.main, last.main)
        assertEquals(1, grid(spec, count = 10).pages)
        assertEquals(0, grid(spec, count = 9, page = 1).page)
        assertEquals(1, grid(spec, count = 1).slots.size)
    }

    @Test fun fourSidesHonorInsetsAndMinTouchSizeOnSmallLargeAndUltrawideDisplays() {
        val displays = listOf(Triple(720, 1600, 3f), Triple(3200, 1440, 3.5f), Triple(1440, 3200, 3.5f),
            Triple(2560, 1600, 2f), Triple(3440, 1440, 1.25f), Triple(1920, 1080, 1.5f))
        for ((w, h, density) in displays) for (edge in MultitaskRailEdge.entries) {
            for (spec in listOf(MultitaskGrid(2, 2, 5, 2, edge), MultitaskGrid(5, 2, 2, 5, edge))) {
                for (n in 1..22) for (p in 0..1) {
                    val layout = grid(spec, w, h, density, n, p)
                    val areas = layout.slots.values
                    assertTrue(StageVacancyPolicy.disjoint(areas))
                    assertTrue(areas.all { it.top >= layout.toolbar.bottom && it.left >= 0 && it.right <= w && it.bottom <= h })
                    assertEquals(w.toLong() * (h - layout.toolbar.bottom), areas.sumOf { it.width.toLong() * it.height })
                    assertTrue(areas.all { minOf(it.width, it.height) >= 48 * density })
                    assertEquals(n.coerceAtMost(layout.mainCapacity), layout.mainIds.size)
                    assertTrue(layout.primary in layout.mainIds)
                    assertTrue(layout.railCapacity in 1..10)
                    assertTrue(areas.size <= layout.mainCapacity + layout.railCapacity)
                }
            }
        }
    }

    @Test fun sameTabletWithFourOrFivePreviewsDoesNotReserveAnEmptySecondColumn() {
        for (count in listOf(4, 5, 6, 8, 10)) {
            val plan = grid(count = 2 + count)
            assertEquals(10, plan.railCapacity)
            assertEquals(1, plan.pages)
            val previews = plan.slots.filterKeys { !plan.isMain(it) }.values
            assertEquals(count, previews.size)
            assertEquals(if (count <= 5) 1 else 2, previews.map { it.left }.distinct().size)
            for (r in previews) {
                val (w, h) = MultitaskLayoutPolicy.contentFit(plan.main.width, plan.main.height, r.width, r.height)
                assertTrue("count=$count rect=$r fit=$w x $h", r.width - w <= 2 && r.height - h <= 2)
            }
        }
        assertEquals(grid(count = 2).newAppRail, grid(count = 3).slots[3])
    }

    @Test fun placementMenuTargetsOnlyExistingPanesAndDoesNotInventEmptyPreviewTransactions() {
        val partial = grid(count = 1)
        assertNull(partial.previewTarget(null))
        assertFalse(partial.isRailDestination(MultitaskLayout.NEW_RAIL_TARGET))
        val full = grid(count = 2)
        assertNull(full.previewTarget(1))
        assertEquals(MultitaskLayout.NEW_RAIL_TARGET, full.previewTarget(null))
        assertTrue(full.isRailDestination(MultitaskLayout.NEW_RAIL_TARGET))
        assertFalse(full.isRailDestination(1))
        val page = grid(count = 16, page = 1)
        assertEquals(13, page.previewTarget(2))
        assertNull(page.previewTarget(14))
        assertEquals(MultitaskDrop.Activate(13, 1), page.placeExisting(2, 13))
        assertEquals(MultitaskDrop.Activate(6, 0), page.placeExisting(6, 1))
        assertNull(page.placeExisting(99, 2))
        assertNull(page.placeExisting(3, 4))
        assertNull(page.placeExisting(1, 1))
        val swapped = (page.placeExisting(1, 2) as MultitaskDrop.Reorder).order
        assertEquals(listOf(2, 1), swapped.take(2))
        assertEquals(page.order.drop(2), swapped.drop(2))
        val added = MultitaskLayoutPolicy.insertLaunchedApp(page.order, 17, 13, 2)
        assertEquals(listOf(1, 2), added.take(2))
        assertEquals(listOf(17, 13, 14), added.drop(12).take(3))
    }

    @Test fun switchingModesOrSlotsCancelsPlacementWithoutErasingSavedGeometry() {
        val ui = WorkspaceUiState(0)
        ui.multitaskRequested = true
        val state = ui.multitask
        state.applyPreset(MultitaskGrid(1, 2, 5, 2).key())
        val key = state.requestedKey
        state.launchHoldPrimary = 4
        state.launchInProgress = true
        state.pendingMainTarget = MultitaskDrop.Activate(2, 1)
        val generation = state.modeGeneration
        ui.stageRequested = true
        assertTrue(state.modeGeneration > generation)
        assertNull(state.launchHoldPrimary)
        assertNull(state.pendingMainTarget)
        assertFalse(state.launchInProgress)
        assertEquals(key, state.requestedKey)
        ui.multitaskRequested = true
        ui.memory.moveToSlot(0)
        state.launchHoldPrimary = 1
        state.launchInProgress = true
        ui.memory.moveToSlot(1)
        assertNull(state.launchHoldPrimary)
        assertFalse(state.launchInProgress)
        assertNull(state.overrideKey)
    }

    @Test fun pointerLiftCommitsOnceAndCancellationNeverDispatchesADrop() {
        val controller = io.github.lengsukq.opaldesk.ui.SpotlightDragController(holdForContext = true)
        val calls = mutableListOf<String>()
        controller.onStart = { calls += "start:" + it.appKey }
        controller.onMove = { calls += "move" }
        controller.onCancel = { calls += "cancel" }
        controller.onDrop = { calls += "commit:" + it.appKey }
        controller.start("a", "App", null, Offset.Zero)
        controller.start("b", "App 2", null, Offset.Zero)
        controller.move(Offset(300f, 40f))
        controller.end(Offset(420f, 600f))
        controller.cancel()
        controller.start("b", "App 2", null, Offset.Zero)
        controller.cancel()
        controller.end(Offset(200f, 900f))
        assertEquals(listOf("start:a", "move", "commit:a", "start:b", "cancel"), calls)
    }

    @Test fun focusMovesOnlyTheChosenPaneAndMultiPaneDragUsesActualSlot() {
        val layout = grid(MultitaskGrid(2, 2))
        assertEquals(4, layout.mainCapacity)
        val r = layout.slots.getValue(4)
        val point = Offset(r.left + .5f * r.width, r.top + .5f * r.height)
        val drop = MultitaskDrop.Activate(7, 3)
        assertEquals(drop, layout.drop(7, point))
        assertEquals(4, layout.launchTarget(point))
        val updated = MultitaskLayoutPolicy.reconcilePanes(layout.order, scene(7), 4, 2, requested = drop)
        assertEquals(listOf(1, 2, 3, 7, 5, 6, 4, 8, 9, 10, 11, 12), updated)
        assertEquals(updated, MultitaskLayoutPolicy.reconcilePanes(updated, scene(3), 4, 7))
        val closed = MultitaskLayoutPolicy.reconcilePanes(updated, scene(7, layout.order - 2), 4, 7)
        assertEquals(listOf(1, 5, 3, 7), closed.take(4))
    }

    @Test fun previewCapacityDoesNotOverrideDisplayQuotaOrWakeSleepingApps() {
        val layout = grid()
        val src = scene(1).copy(maxVdCount = 6, softVdBudget = 3)
        val sleeping = src.copy(windows = src.windows.map {
            if (it.windowId == 3) it.copy(state = BridgeProtocol.WinState.HIBERNATED) else it })
        val fits = multitaskFitTargets(sleeping, layout, 88)
        assertEquals(listOf(1, 2, 4), fits.map { it.id })
        assertEquals(listOf(1, 2), multitaskFitTargets(src.copy(resourceProtected = true), layout, 88).map { it.id })
        assertTrue(multitaskFitTargets(src.copy(maxVdCount = 1), layout, 88).size <= 1)
    }

    @Test fun longMixedTemplateKeySurvivesPortableWorkspaceSnapshot() {
        var spec = MultitaskGrid(5, 2, 5, 2, MultitaskRailEdge.RIGHT)
        repeat(10) { n ->
            spec = spec.withOrientation(true, n, MultitaskSlotOrientation.PORTRAIT)
                .withOrientation(false, n, MultitaskSlotOrientation.LANDSCAPE)
        }
        val layout = grid(spec, w = 4000, h = 4000, d = 1f, count = 12)
        assertTrue(spec.key().length > 40)
        val saved = WorkspaceSnapshotPolicy.capture(scene(1), WorkspaceLaunchMode.MULTITASK, layout = layout)!!
        assertEquals(spec.key(), saved.preset)
        assertEquals(spec, MultitaskGrid.fromKey(saved.preset))
        val key = WorkspaceMemoryKey(0, WorkspaceLaunchMode.MULTITASK)
        val json = WorkspaceMemoryCodec.encode(WorkspaceMemoryState(mapOf(key to WorkspaceMemoryEntry(snapshot = saved))))
        assertTrue(json.contains("\"preset\":\"${spec.legacyKey()}\""))
        assertTrue(json.contains("\"orientedPreset\":\"${spec.key()}\""))
        assertEquals(spec.key(), WorkspaceMemoryCodec.decode(json)!!.entry(0, WorkspaceLaunchMode.MULTITASK).snapshot?.preset)
        val old = json.replace(",\"orientedPreset\":\"${spec.key()}\"", "")
        assertEquals(spec.legacyKey(), WorkspaceMemoryCodec.decode(old)!!.entry(0, WorkspaceLaunchMode.MULTITASK).snapshot?.preset)
    }

    @Test fun portableWorkspaceSnapshotRestoresSavedDimensionsEvenWhenNamedPresetWasRemoved() {
        val spec = MultitaskGrid(2, 2, 4, 2, MultitaskRailEdge.LEFT)
        val layout = grid(spec)
        val saved = WorkspaceSnapshotPolicy.capture(scene(1), WorkspaceLaunchMode.MULTITASK, layout = layout)!!
        assertEquals(spec, MultitaskGrid.fromKey(saved.preset))
        val restored = grid(MultitaskGrid.fromKey(saved.preset))
        assertEquals(layout.slots, restored.slots)
        assertEquals(layout.order, WorkspaceSnapshotPolicy.restoreOrder(saved, scene(1)))
    }
}
