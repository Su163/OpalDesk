package io.github.lengsukq.opaldesk.compositor

import android.os.Binder
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class StageRailDropTransactionTest {
    private val active = StageTaskGroup(1, "main", setOf(11))
    private val source = StageTaskGroup(2, "source", setOf(12))
    private val target = StageTaskGroup(3, "target", setOf(13))
    private val groups = StageTaskGroups(listOf(active, source, target), active.id)
    private val scope = StageRailScope(2, 19L, null, 42L)
    private fun member(id: Int) = CompositorWindow(id, "pkg$id", "", "", BridgeProtocol.WinState.LIVE,
        BridgeProtocol.Presentation.FLOATING, WindowRect(100, 100, 400, 400), 300, 300, 240,
        id + 100, id + 200, id, id == 11, 1L, true,
        displayUniqueId = "display$id", stageParked = id != 11)
    private val scene = CompositorScene(windows = listOf(member(11), member(12), member(13)), chromeRendererGeneration = 42L)
    private val owner = StageRailPickupOwner.capture(source, groups, scope, scene)!!
    private fun released(drop: StageRailDrop = StageRailDrop.Merge, lifetime: StageRailLifetime = StageRailLifetime()) =
        StageRailDropRequest(owner, drop, lifetime)
    private fun replace(id: Int, transform: (CompositorWindow) -> CompositorWindow) =
        scene.copy(windows = scene.windows.map { if (it.windowId == id) transform(it) else it })

    @Test fun validReleaseIsAdmittedOnceWithoutMakingAnimationAFalseIdentityChange() {
        val release = released()
        val next = scene.copy(seq = 125, windows = scene.windows.map {
            it.copy(zOrder = it.zOrder + 1, snapshotVersion = 75L, frame = WindowRect(101, 100, 401, 400))
        })
        assertTrue(release.consume(groups, scope, next))
        assertTrue(release.matches(groups, scope, next))
        assertFalse(release.consume(groups, scope, next))
    }

    @Test fun switchingActiveGroupOrReplacingMembershipAfterReleaseCannotRedirectMerge() {
        assertFalse(released().consume(groups.copy(activeId = target.id), scope, scene))
        assertFalse(released().consume(groups.copy(groups = listOf(active.copy(windows = setOf(13)), source, target)), scope, scene))
        assertFalse(released().consume(groups.copy(groups = listOf(active, source.copy(windows = emptySet()), target)), scope, scene))
    }

    @Test fun slotRevisionAndRendererArePartOfTheSameTransactionIdentity() {
        assertFalse(released().consume(groups, scope.copy(slot = 3), scene))
        assertFalse(released().consume(groups, scope.copy(revision = 20L), scene))
        assertFalse(released().consume(groups, scope.copy(renderer = 43L), scene.copy(chromeRendererGeneration = 43L)))
        assertFalse(released().consume(groups, scope.copy(revision = null), scene))
    }

    @Test fun daemonOwnerAndSessionGenerationAreNotInterchangeableEvenForIdenticalGroups() {
        val grant = DesktopRenderGrant(Binder(), Binder(), 42L, -1)
        val captured = scope.copy(grant = grant)
        val pickup = StageRailPickupOwner.capture(source, groups, captured, scene)!!
        fun consume(replacement: DesktopRenderGrant?) = StageRailDropRequest(pickup, StageRailDrop.Merge, StageRailLifetime())
            .consume(groups, captured.copy(grant = replacement), scene)
        assertTrue(consume(grant))
        assertFalse(consume(grant.copy(generation = 43L)))
        assertFalse(consume(grant.copy(owner = Binder())))
        assertFalse(consume(grant.copy(daemon = Binder())))
        assertFalse(consume(grant.copy(remoteDisplayId = 44)))
        assertFalse(consume(null))
    }

    @Test fun sourceAndActiveWindowIdsAloneNeverAuthorizeReplacedTasksOrDisplays() {
        val changes: List<(CompositorWindow) -> CompositorWindow> = listOf(
            { it.copy(pkg = "different.app") }, { it.copy(userId = 10) }, { it.copy(taskId = 900) },
            { it.copy(displayId = 901) }, { it.copy(displayUniqueId = "reused-display") },
            { it.copy(taskVerified = false) },
        )
        for (id in listOf(11, 12)) {
            for (change in changes) assertFalse(released().consume(groups, scope, replace(id, change)))
        }
    }

    @Test fun reorderAlsoOwnsTheActualDestinationAndDoesNotAcceptAnIdThatAppearedAfterDown() {
        val drop = StageRailDrop.Reorder(target.id)
        assertTrue(released(drop).consume(groups, scope, scene))
        assertFalse(released(drop).consume(groups, scope, replace(13) { it.copy(taskId = 800) }))
        assertFalse(released(drop).consume(groups, scope, replace(13) { it.copy(displayUniqueId = "replacement") }))
        assertFalse(released(drop).consume(groups.copy(groups = listOf(active, source, target.copy(windows = emptySet()))), scope, scene))
        val late = StageTaskGroup(4, "new", setOf(14))
        assertFalse(released(StageRailDrop.Reorder(4)).consume(groups.copy(groups = groups.groups + late),
            scope, scene.copy(windows = scene.windows + member(14))))
    }

    @Test fun focusLossAfterUpCannotBeUndoneByAReplacementLifetimeOrRetry() {
        val carry = StageRailCarryState()
        val release = released(lifetime = carry.lifetime)
        carry.invalidate() // The real lifecycle/window-focus observer calls this method.
        assertTrue(carry.lifetime.valid)
        assertFalse(release.consume(groups, scope, scene))
        assertFalse(release.consume(groups, scope, scene))
        assertTrue(released(lifetime = carry.lifetime).consume(groups, scope, scene))
    }

    @Test fun busyRecompositionAfterReleaseDoesNotSelfRevokeButLaterFocusLossStillDoes() {
        val carry = StageRailCarryState()
        val release = released(lifetime = carry.lifetime)
        carry.invalidateGesture() // Admission itself changes busy.
        assertTrue(release.consume(groups, scope, scene))
        assertTrue(release.matches(groups, scope, scene))
        carry.invalidate()
        assertFalse(release.matches(groups, scope, scene))
    }

    @Test fun aFailedValidationCannotBeReplayedAfterTheSameIdsReturn() {
        val request = released()
        assertFalse(request.consume(groups, scope, replace(12) { it.copy(displayId = 800) }))
        assertFalse(request.consume(groups, scope, scene))
        val valid = released()
        assertTrue(valid.consume(groups, scope, scene))
        assertFalse(valid.matches(groups, scope, replace(11) { it.copy(taskId = 800) }))
    }
}
