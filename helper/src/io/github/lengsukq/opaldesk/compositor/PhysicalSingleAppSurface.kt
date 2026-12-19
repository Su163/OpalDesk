package io.github.lengsukq.opaldesk.compositor

import android.view.ViewTreeObserver

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import kotlinx.coroutines.delay

private const val WAIT_FOR_APP_MS = 10_000L

@Composable
internal fun PhysicalSingleAppSurface(
    session: PhysicalSingleAppSession,
    grant: DesktopRenderGrant?,
    cursorPosition: (() -> Offset?)?,
    onExit: () -> Unit,
) {
    val view = LocalView.current
    KeepSingleAppOnRequestedDisplay(session.displayId, onExit)
    val status by BridgeClient.statusFlow.collectAsState()
    val scene by BridgeClient.sceneFlow.collectAsState()
    val id by session.windowId.collectAsState()
    val window = scene.windows.firstOrNull { session.ownsWindow(it, id) }
    val taskReady = window?.let { it.taskVerified && it.isLive } == true
    var startingTimedOut by remember(session, id) { mutableStateOf(false) }
    var taskWasReady by remember(session, id) { mutableStateOf(false) }
    LaunchedEffect(session, id, taskReady) {
        if (taskReady) taskWasReady = true
        else if (!taskWasReady) {
            delay(WAIT_FOR_APP_MS)
            startingTimedOut = true
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        LaunchedEffect(session, grant, status.connected, view, width, height) {
            if (grant == null || !status.connected || width <= 0 || height <= 0) return@LaunchedEffect
            withFrameNanos { }
            val target = view.display
            if (target?.isValid != true || target.displayId != session.displayId) return@LaunchedEffect
            DesktopSessionCoordinator.reportRendererReady(grant, target.displayId) {
                if (view.display?.takeIf { it.isValid }?.displayId == session.displayId) session.open(grant, width, height)
            }
        }
        val failed = !status.connected || id < 0 ||
            (!taskReady && startingTimedOut) || (window == null && taskWasReady)
        if (window != null && !failed && grant != null) {
            val aspect = window.contentWidth.coerceAtLeast(1).toFloat() / window.contentHeight.coerceAtLeast(1)
            CompositionLocalProvider(LocalDesktopRenderGrant provides grant) {
                Box(Modifier.aspectRatio(aspect)) {
                    WindowSurfaceHost(
                        window = window, workspaceMode = WorkspaceMode.DESKTOP, headerHeightPx = 0,
                        topCropPreviewDp = 0,
                        onTouchFocusRequested = {
                            BridgeClient.sendWindowActionAsync(window.windowId, BridgeProtocol.WinAction.FOCUS)
                        },
                    )
                }
            }
        } else {
            OpalText(
                stringResource(if (failed) R.string.display_single_app_unavailable else R.string.display_single_app_starting),
                color = Color.White,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
        OpalButton(
            stringResource(R.string.display_single_app_exit), onExit,
            modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
            compact = true,
        )
        cursorPosition?.let { MacVirtualPointerCursor(positionPx = it) }
    }
}


/** Android can move a direct Activity to the handset when its monitor disappears. */
@Composable
private fun KeepSingleAppOnRequestedDisplay(displayId: Int, onExit: () -> Unit) {
    val view = LocalView.current
    val exit by rememberUpdatedState(onExit)
    DisposableEffect(view, displayId) {
        var exitPosted = false
        val listener = ViewTreeObserver.OnPreDrawListener {
            val allowed = view.display?.takeIf { it.isValid }?.displayId == displayId
            if (!allowed && !exitPosted) {
                exitPosted = true
                view.post { exit() }
            }
            allowed
        }
        val observer = view.viewTreeObserver
        observer.addOnPreDrawListener(listener)
        onDispose {
            val current = if (observer.isAlive) observer else view.viewTreeObserver
            current.removeOnPreDrawListener(listener)
        }
    }
}
