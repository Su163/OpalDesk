package io.github.lengsukq.opaldesk.compositor

import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.sendWindowActionAsyncImpl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun rememberPaneTabUiActions(ui: WorkspaceUiState): PaneTabUiActions {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val grant = LocalDesktopRenderGrant.current
    return remember(ui, ctx, scope, grant) { PaneTabUiActions(ui, ctx, scope, grant) }
}

/**
 * Scene-facing execution for the pane tab bars.
 *
 * Every command is an explicit user action. A tab click first records a pending switch, asks the
 * daemon to focus/wake the target (with an explicit main-pane index), then waits for the same
 * identity to own a live display, a verified task and a rendered first frame before the model
 * commits the selection. Only after that commit is the previously selected window minimized to
 * the background. Only an explicit tap/add may start an unloaded tab; nothing is launched by
 * restoration or prewarm, and nothing closes a window except an explicit close.
 */
internal class PaneTabUiActions(
    private val ui: WorkspaceUiState,
    private val context: Context,
    private val scope: CoroutineScope,
    private val grant: DesktopRenderGrant?,
) {
    private var switchJob: Job? = null
    private var token = 0L

    private val state get() = ui.multitask

    private fun zh(): Boolean = context.resources.configuration.locales[0].language == "zh"

    private fun toast(cn: String, en: String) {
        Toast.makeText(context, if (zh()) cn else en, Toast.LENGTH_SHORT).show()
    }

    private fun otherMainBefore(slot: PaneTabSlot): Int? =
        state.currentLayout?.mainIds?.getOrNull(PaneTabUiPolicy.other(slot).ordinal)

    /** Focus [window] and ask for the explicit main-pane index of [slot]. */
    private fun requestFocus(slot: PaneTabSlot, window: CompositorWindow) {
        state.pendingMainTarget = MultitaskDrop.Activate(window.windowId, slot.ordinal)
        val expectedPkg = window.pkg
        val expectedKey = window.appKey
        BridgeClient.sendWindowActionAsyncImpl(
            window.windowId,
            BridgeProtocol.WinAction.FOCUS,
            grant,
            stillTargets = { current ->
                ui.multitaskRequested && current.windows.any { it.windowId == window.windowId && it.pkg == expectedPkg && it.appKey == expectedKey }
            },
        )
    }

    /**
     * Drives one tab into [slot] and waits until it can be shown. Returns true only when the same
     * identity is the main window of the slot, the other pane did not change, and the target has
     * display + verified task + live content + a rendered first frame.
     */
    private suspend fun driveMain(
        my: Long,
        slot: PaneTabSlot,
        entry: PaneTabEntry,
        deadline: Long,
        otherBefore: Int?,
    ): Boolean {
        var focusRequested = false
        while (true) {
            if (token != my) return false
            val windows = BridgeClient.sceneFlow.value.windows
            val resolved = PaneTabUiPolicy.resolution(entry, windows)
            val window = resolved.window
            val layout = state.currentLayout
            val mainIds = layout?.mainIds.orEmpty()
            if (window != null && !resolved.ambiguous) {
                if (!focusRequested) {
                    requestFocus(slot, window)
                    focusRequested = true
                }
                val otherOk = otherBefore == null || mainIds.getOrNull(PaneTabUiPolicy.other(slot).ordinal) == otherBefore
                val rendered = LiveWindowPreviewRegistry.hasRenderedSurface(window.windowId)
                val inSlot = mainIds.getOrNull(slot.ordinal) == window.windowId
                if (inSlot && otherOk && PaneTabUiPolicy.readiness(window, rendered) == PaneTabUiReadiness.READY) {
                    return true
                }
                // The layout layer clears a satisfied activation request; re-arm it only while the
                // target still has to be focused or moved into its explicit main-pane index.
                if (state.pendingMainTarget == null && (!window.focused || !inSlot)) {
                    state.pendingMainTarget = MultitaskDrop.Activate(window.windowId, slot.ordinal)
                }
            }
            if (SystemClock.uptimeMillis() >= deadline) return false
            delay(POLL_MS)
        }
    }

    /**
     * Runs a focus-and-wait flow. When [reqId] is non-null, a pending switch is cancelled and the
     * old focus is best-effort restored if this flow ends without committing it (timeout, cancel
     * or a newer tap superseding it).
     */
    private fun runSwitchFlow(reqId: Long?, oldSelected: PaneTabEntry?, block: suspend (Long) -> Unit) {
        // A new command supersedes any pending intent that is not the one it is about to drive.
        val previousPending = state.paneTabs.pendingSwitch
        if (previousPending != null && previousPending.requestId != reqId) {
            state.paneTabs = state.paneTabs.cancelSwitch(previousPending.requestId).state
        }
        val my = ++token
        switchJob?.cancel()
        state.paneTabSwitching = true
        switchJob = scope.launch {
            try {
                block(my)
            } catch (c: CancellationException) {
                throw c
            } finally {
                if (token == my) {
                    state.paneTabSwitching = false
                    state.pendingMainTarget = null
                    switchJob = null
                    if (reqId != null) {
                        val pending = state.paneTabs.pendingSwitch
                        if (pending != null && pending.requestId == reqId) {
                            state.paneTabs = state.paneTabs.cancelSwitch(reqId).state
                            restoreFocus(oldSelected)
                        }
                    }
                }
            }
        }
    }

    private fun restoreFocus(oldSelected: PaneTabEntry?) {
        val entry = oldSelected ?: return
        val window = entry.windowIn(BridgeClient.sceneFlow.value.windows) ?: return
        if (window.isMinimized || window.isHibernated || window.displayId <= 0) return
        BridgeClient.sendWindowActionAsyncImpl(
            window.windowId,
            BridgeProtocol.WinAction.FOCUS,
            grant,
            stillTargets = { current -> current.windows.any { it.windowId == window.windowId && it.appKey == window.appKey } },
        )
    }

    /** Called only after a successful commit: the old selection becomes a background tab. */
    private fun minimizeOld(slot: PaneTabSlot, oldSelected: PaneTabEntry?) {
        val entry = oldSelected ?: return
        val selected = state.paneTabs.group(slot).selected
        if (selected?.key == entry.key) return
        val window = entry.windowIn(BridgeClient.sceneFlow.value.windows) ?: return
        if (window.isMinimized || window.isFullscreen) return
        if (window.windowId in state.currentLayout?.mainIds.orEmpty()) return
        BridgeClient.sendWindowActionAsyncImpl(
            window.windowId,
            BridgeProtocol.WinAction.MINIMIZE,
            grant,
            stillTargets = { current -> current.windows.any { it.windowId == window.windowId && it.appKey == window.appKey } },
        )
    }

    private fun minimizeEntry(entry: PaneTabEntry?) {
        val target = entry ?: return
        val window = target.windowIn(BridgeClient.sceneFlow.value.windows) ?: return
        if (window.isMinimized || window.isFullscreen) return
        if (window.windowId in state.currentLayout?.mainIds.orEmpty()) return
        BridgeClient.sendWindowActionAsyncImpl(
            window.windowId,
            BridgeProtocol.WinAction.MINIMIZE,
            grant,
            stillTargets = { current -> current.windows.any { it.windowId == window.windowId && it.appKey == window.appKey } },
        )
    }

    private fun startPendingSwitch(slot: PaneTabSlot, entry: PaneTabEntry, oldSelected: PaneTabEntry?,
        reqId: Long, allowLaunch: Boolean = false) {
        runSwitchFlow(reqId, oldSelected) { my ->
            val otherBefore = otherMainBefore(slot)
            val missing = PaneTabUiPolicy.resolution(entry, BridgeClient.sceneFlow.value.windows).window == null
            if (allowLaunch && missing) {
                launchNewWorkspaceApp(context, scope, ui, entry.pkg, entry.activityClass, entry.userId,
                    entry.shortcutId, PaneTabUiPolicy.title(entry, null, emptyMap()),
                    stillAllowed = { ui.multitaskRequested })
            }
            val timeout = if (allowLaunch && missing) 30_000L else SWITCH_TIMEOUT_MS
            if (driveMain(my, slot, entry, now() + timeout, otherBefore)) {
                val commit = state.paneTabs.commitSwitch(reqId)
                if (commit.accepted) {
                    state.paneTabs = commit.state
                    state.pendingMainTarget = null
                    minimizeOld(slot, oldSelected)
                }
            } else if (token == my) {
                toast("切换超时：目标窗口尚未就绪", "Switch timed out: the target window is not ready")
            }
        }
    }

    /** Brings the group's already-committed selection into its main pane (close/move follow-up). */
    private fun activateSelection(slot: PaneTabSlot, minimizeAfter: PaneTabEntry? = null) {
        val entry = state.paneTabs.group(slot).selected ?: return
        runSwitchFlow(null, null) { my ->
            val otherBefore = otherMainBefore(slot)
            if (driveMain(my, slot, entry, now() + SWITCH_TIMEOUT_MS, otherBefore)) minimizeEntry(minimizeAfter)
        }
    }

    private fun now(): Long = SystemClock.uptimeMillis()

    /**
     * User tap on a tab. Registers pending intent first and never commits on a tap alone. A tap
     * on an unloaded tab is the explicit user request that may start it.
     */
    fun switchTo(slot: PaneTabSlot, key: String) {
        if (!ui.multitaskRequested) return
        val tabs = state.paneTabs
        val group = tabs.group(slot)
        val entry = group.tabs.firstOrNull { it.key == key } ?: return
        if (state.launchInProgress || state.interacting) {
            toast("正在处理其他操作，请稍后切换", "Busy with another action; try the switch again")
            return
        }
        val resolved = PaneTabUiPolicy.resolution(entry, BridgeClient.sceneFlow.value.windows)
        if (resolved.ambiguous) {
            toast("匹配到多个同名窗口，无法切换", "More than one matching window; cannot switch")
            return
        }
        if (resolved.window == null) {
            // A user tap is the explicit request required to load an unloaded tab.
            if (group.selectedKey == key) return
            val oldSelected = group.selected
            val change = tabs.requestSwitch(slot, key)
            if (!change.accepted) return
            val pending = change.state.pendingSwitch ?: return
            state.paneTabs = change.state
            startPendingSwitch(slot, entry, oldSelected, pending.requestId, allowLaunch = true)
            return
        }
        if (group.selectedKey == key) return
        val oldSelected = group.selected
        val change = tabs.requestSwitch(slot, key)
        if (!change.accepted) return
        val pending = change.state.pendingSwitch ?: return
        state.paneTabs = change.state
        startPendingSwitch(slot, entry, oldSelected, pending.requestId)
    }

    /** Adds a candidate window or unloaded preview entry. Loaded candidates become selected once ready. */
    fun addCandidate(slot: PaneTabSlot, candidate: PaneTabCandidate) {
        if (!ui.multitaskRequested) return
        if (state.launchInProgress || state.interacting) {
            toast("正在处理其他操作，请稍后添加", "Busy with another action; try adding again")
            return
        }
        val before = state.paneTabs
        if (before.contains(candidate.entry.key)) return
        val oldSelected = before.group(slot).selected
        val loaded = candidate.window != null ||
            PaneTabUiPolicy.resolution(candidate.entry, BridgeClient.sceneFlow.value.windows).window != null
        val change = if (candidate.fromPreview) {
            before.addFromPreview(slot, candidate.entry.key, selectWhenReady = true)
        } else {
            before.addTab(slot, candidate.entry, selectWhenReady = true)
        }
        if (!change.accepted) return
        state.paneTabs = change.state
        val pending = change.state.pendingSwitch
        if (pending == null || pending.slot != slot || pending.key != candidate.entry.key) return
        startPendingSwitch(slot, candidate.entry, oldSelected, pending.requestId, allowLaunch = !loaded)
    }

    /** Explicit close: removes the tab and asks the daemon to close exactly that window. */
    fun closeTab(slot: PaneTabSlot, key: String) {
        val before = state.paneTabs
        val entry = before.group(slot).tabs.firstOrNull { it.key == key } ?: return
        val wasSelected = before.group(slot).selectedKey == key
        val change = before.closeTab(slot, key)
        if (!change.accepted) return
        state.paneTabs = change.state
        val window = entry.windowIn(BridgeClient.sceneFlow.value.windows)
        if (window != null) {
            BridgeClient.sendWindowActionAsyncImpl(
                window.windowId,
                BridgeProtocol.WinAction.CLOSE,
                grant,
                stillTargets = { current -> current.windows.any { it.windowId == window.windowId && it.appKey == window.appKey } },
            )
        }
        if (wasSelected) {
            val next = change.state.group(slot).selected
            if (next != null && next.key != key &&
                PaneTabUiPolicy.resolution(next, BridgeClient.sceneFlow.value.windows).window != null
            ) {
                activateSelection(slot)
            }
        }
    }

    /** Explicit close of an ungrouped preview entry (never triggered implicitly). */
    fun closePreview(key: String) {
        val before = state.paneTabs
        val entry = before.previewRail.firstOrNull { it.key == key } ?: return
        val change = before.closeFromPreview(key)
        if (!change.accepted) return
        state.paneTabs = change.state
        val window = entry.windowIn(BridgeClient.sceneFlow.value.windows) ?: return
        BridgeClient.sendWindowActionAsyncImpl(
            window.windowId,
            BridgeProtocol.WinAction.CLOSE,
            grant,
            stillTargets = { current -> current.windows.any { it.windowId == window.windowId && it.appKey == window.appKey } },
        )
    }

    /** Reorder within the same bar (menu arrows now; a future drag reorder reuses this). */
    fun reorder(slot: PaneTabSlot, key: String, toIndex: Int) {
        val change = state.paneTabs.reorderTab(slot, key, toIndex)
        if (change.accepted) state.paneTabs = change.state
    }

    /**
     * Moves a tab to the other group. The only tab of a group is not movable (the source slot
     * would have no selectable tab while the window still occupied it). If the destination has
     * no committed selection, the moved tab is explicitly requested there; a selected tab is
     * always brought back to its source slot through the adjacent tab.
     */
    fun moveToOtherGroup(slot: PaneTabSlot, key: String) {
        if (!ui.multitaskRequested) return
        val before = state.paneTabs
        val group = before.group(slot)
        val entry = group.tabs.firstOrNull { it.key == key } ?: return
        if (group.tabs.size <= 1) {
            toast("这一区只有这一个标签，请先添加另一个标签再跨区移动", "Add another tab before moving the only tab of a pane")
            return
        }
        val target = PaneTabUiPolicy.other(slot)
        val selectedBefore = group.selected
        val change = before.moveTab(slot, target, key)
        if (!change.accepted) return
        state.paneTabs = change.state
        val destSelected = change.state.group(target).selected
        if (destSelected == null) {
            val req = state.paneTabs.requestSwitch(target, key)
            val destPending = req.state.pendingSwitch
            if (req.accepted && destPending != null) {
                state.paneTabs = req.state
                val reqId = destPending.requestId
                runSwitchFlow(reqId, null) { my ->
                    if (selectedBefore?.key == key) {
                        val src = state.paneTabs.group(slot).selected
                        if (src != null && src.key != key) driveMain(my, slot, src, now() + SWITCH_TIMEOUT_MS, otherMainBefore(slot))
                    }
                    val destOther = otherMainBefore(target)
                    if (driveMain(my, target, entry, now() + SWITCH_TIMEOUT_MS, destOther)) {
                        val commit = state.paneTabs.commitSwitch(reqId)
                        if (commit.accepted) state.paneTabs = commit.state
                    } else if (token == my) {
                        toast("跨区移动未完成：目标窗口尚未就绪", "Cross-pane move incomplete: target window not ready")
                    }
                }
                return
            }
        }
        if (selectedBefore?.key == key) {
            val src = state.paneTabs.group(slot).selected
            if (src != null && src.key != key) {
                activateSelection(slot, minimizeAfter = entry.takeIf { destSelected != null })
            }
        }
    }

    /**
     * Moves a tab back to the ungrouped preview rail. The window is never closed. A selected tab
     * hands its slot to the adjacent tab when one is loaded; the removed window then naturally
     * returns to the preview rail instead of staying in a main pane.
     */
    fun moveToPreview(slot: PaneTabSlot, key: String) {
        if (!ui.multitaskRequested) return
        val before = state.paneTabs
        val group = before.group(slot)
        val selectedBefore = group.selected
        val change = before.moveTabToPreview(slot, key)
        if (!change.accepted) return
        state.paneTabs = change.state
        if (selectedBefore?.key == key) {
            val next = change.state.group(slot).selected
            if (next != null && next.key != key &&
                PaneTabUiPolicy.resolution(next, BridgeClient.sceneFlow.value.windows).window != null
            ) {
                // Deliberately no minimizeAfter: the removed window stays visible as a preview tile.
                activateSelection(slot)
            }
        }
    }

    private companion object {
        const val SWITCH_TIMEOUT_MS = 7_000L
        const val POLL_MS = 60L
    }
}
