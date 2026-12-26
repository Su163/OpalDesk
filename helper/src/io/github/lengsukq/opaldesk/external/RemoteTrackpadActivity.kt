package io.github.lengsukq.opaldesk.external

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.core.view.WindowCompat
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.gamepadpanel.TouchGamepadDialog
import io.github.lengsukq.opaldesk.openConsoleOnPrimaryDisplay
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.OpalLocalePolicy
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.ui.OpalImeFocusTracker
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalTheme
import io.github.lengsukq.opaldesk.ui.WorkstationKeyDispatcher
import io.github.lengsukq.opaldesk.l10n.packString

/**
 * Display 0 Precision Multi-Touch Trackpad & Control Deck supporting BOTH:
 * 1. Physical Direct Extended external monitors (USB-C / HDMI where [io.github.lengsukq.opaldesk.ExternalDesktopActivity]
 *    runs directly on Display N > 0), dispatching zero-lag in-process cursor/touch/scroll via [ExternalTrackpadBridge].
 * 2. Active Wireless / USB OpalCast desktop sessions, injecting 120Hz `FLAG_ONEWAY` events onto `OpalDesk-Remote`.
 *
 * Lives on its own Display 0 task (`taskAffinity=".trackpad"`) so it never collides with
 * [io.github.lengsukq.opaldesk.ExternalDesktopActivity] on the external or remote display.
 */
class RemoteTrackpadActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(OpalLocalePolicy.wrapContext(newBase))
    }

    private var touchGamepadDialog: TouchGamepadDialog? = null

    private fun showTouchGamepad() {
        touchGamepadDialog?.dismiss()
        TouchGamepadDialog(this, HostTouchGamepadPort.forFocusedWindow(this),
            io.github.lengsukq.opaldesk.input.InputLabPrefs.classicLayout(this)).also { dialog ->
            touchGamepadDialog = dialog
            dialog.setOnDismissListener { if (touchGamepadDialog === dialog) touchGamepadDialog = null }
            dialog.show()
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val remoteCursorPosState = mutableStateOf(Offset(960f, 540f))
    private var isRemotePrimaryPressed = false
    private var projectionPort: ProjectionTrackpadPort? = null
    private var projectionSwipe = false
    private var projectionSession = false
    private var workspaceInput: RemoteWorkspaceInput? = null
    private var controlSurfaceVisible = false
    private var hostResumed = false

    private fun syncWorkspaceInput() {
        val decor = window.decorView
        workspaceInput?.setVisible(hostResumed && controlSurfaceVisible && decor.isShown &&
            decor.isAttachedToWindow && decor.display?.displayId == Display.DEFAULT_DISPLAY,
            windowFocused = hasWindowFocus())
    }

    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        syncWorkspaceInput()
    }

    private val trackpadCloser: () -> Unit = {
        runOnUiThread { finish() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.hydrateFlows(applicationContext)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val initialTarget = ExternalTrackpadPolicy.resolveTrackpadTarget(
            remote = BridgeClient.remoteStatusFlow.value,
            session = ExternalTrackpadBridge.sessionFlow.value,
        )
        OpalLogStore.i("PhoneTrackpad", "created target=$initialTarget directSink=${ExternalTrackpadBridge.getDirectSink() != null}")
        when (initialTarget) {
            TrackpadTargetMode.NONE -> {
                Toast.makeText(this, packString(R.string.toast_not_in_external_or_cast), Toast.LENGTH_SHORT).show()
                finish()
                return
            }
            TrackpadTargetMode.PHYSICAL_PRESENTATION -> {
                ExternalTrackpadLauncher.openPhoneTrackpad(this)
                finish()
                return
            }
            TrackpadTargetMode.REMOTE_CAST -> {
                val initialRemote = BridgeClient.remoteStatusFlow.value
                projectionSession = initialRemote.hasActiveProjectionDesktop
                projectionPort = ProjectionTrackpadPort.create(initialRemote)
                if (projectionSession && projectionPort == null) {
                    finish()
                    return
                }
                val initW = initialRemote.width.coerceAtLeast(640)
                val initH = initialRemote.height.coerceAtLeast(480)
                val center = Offset(initW * 0.5f, initH * 0.5f)
                remoteCursorPosState.value = center
                BridgeClient.updateRemoteTrackpadCursor(center)
            }
            TrackpadTargetMode.PHYSICAL_DIRECT_EXTENDED -> Unit
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    sendBackToFocusedWindow()
                }
            },
        )

        setContent {
            OpalTheme {
                val isDark = OpalPalette.isDark
                val remote by BridgeClient.remoteStatusFlow.collectAsState()
                val extSession by ExternalTrackpadBridge.sessionFlow.collectAsState()
                val ownership by ExternalTrackpadBridge.ownershipFlow.collectAsState()
                val daemonStatus by BridgeClient.statusFlow.collectAsState()
                val grantPhase by io.github.lengsukq.opaldesk.DesktopSessionCoordinator.phase.collectAsState()
                val scene by BridgeClient.sceneFlow.collectAsState()
                val imeState by BridgeClient.imeStateFlow.collectAsState()
                val localTextFieldFocused by OpalImeFocusTracker.localComposeTextFieldFocusedFlow.collectAsState()
                var trackpadImeBarVisible by remember { mutableStateOf(false) }
                val targetMode = ExternalTrackpadPolicy.resolveTrackpadTarget(remote, extSession)
                LaunchedEffect(targetMode, ownership.sink != null) {
                    if (targetMode == TrackpadTargetMode.PHYSICAL_DIRECT_EXTENDED) {
                        OpalLogStore.i("PhoneTrackpad", "direct_ready=${ownership.sink != null}")
                    }
                }

                val focusedLiveDisplayId = scene.focusedWindow
                    ?.takeIf { !it.isMinimized && it.isLive }
                    ?.displayId ?: -1
                val trackpadFocusFlags = WorkstationKeyDispatcher.resolveCompositorWindowFocusFlags(
                    focusedWindowDisplayId = focusedLiveDisplayId,
                    windowLocalImeActive = imeState.bridgeImeActive ||
                        imeState.effectiveWindowImePolicy == BridgeProtocol.DisplayImePolicy.LOCAL,
                    localOverlayNeedsFocus = trackpadImeBarVisible,
                    localTextFieldFocused = localTextFieldFocused,
                    hostSoftImeVisible = trackpadImeBarVisible,
                    isForegroundActivityWindow = true,
                )
                LaunchedEffect(trackpadFocusFlags) {
                    WorkstationKeyDispatcher.applyCompositorWindowFocusFlags(window, trackpadFocusFlags)
                }

                LaunchedEffect(isDark) {
                    val ctrl = WindowCompat.getInsetsController(window, window.decorView)
                    ctrl.isAppearanceLightStatusBars = !isDark
                    ctrl.isAppearanceLightNavigationBars = !isDark
                }

                val projectionTargetMatches = projectionPort?.matches(remote) ?: !projectionSession
                LaunchedEffect(targetMode, projectionTargetMatches) {
                    if (!projectionTargetMatches) {
                        finish()
                        return@LaunchedEffect
                    }
                    if (targetMode != TrackpadTargetMode.REMOTE_CAST) cancelRemotePrimary()
                    if (targetMode == TrackpadTargetMode.NONE) {
                        finish()
                    } else if (targetMode == TrackpadTargetMode.PHYSICAL_PRESENTATION) {
                        ExternalTrackpadLauncher.openPhoneTrackpad(this@RemoteTrackpadActivity)
                        finish()
                    }
                }

                if (targetMode == TrackpadTargetMode.PHYSICAL_DIRECT_EXTENDED) {
                    val summary = extSession.summary.ifBlank { "外接扩展屏" }
                    val directSink = ownership.sink
                    val grant = ownership.owner?.let(DesktopSessionCoordinator::renderGrant)
                        .takeIf { grantPhase == io.github.lengsukq.opaldesk.DesktopSessionPhase.ACTIVE }
                    val physical = rememberPhysicalWorkspaceMouse(this@RemoteTrackpadActivity, ownership, grant,
                        directSink.takeIf { !extSession.isWirelessDisplay }) { currentGrant ->
                        val sink = requireNotNull(directSink)
                        PhysicalWorkspaceMouse(this@RemoteTrackpadActivity, ownership, currentGrant,
                            targetAlive = { display?.displayId == Display.DEFAULT_DISPLAY &&
                                ExternalTrackpadBridge.getDirectSink() === sink },
                            bounds = { PhoneOutputSize(sink.currentSurfaceWidthPx(), sink.currentSurfaceHeightPx()) },
                            cursor = { Offset(sink.currentCursorX(), sink.currentCursorY()) },
                            move = sink::moveCursorBy, primary = sink::setPrimaryButton, tap = sink::tapPrimary, secondary = sink::tapAirSecondary,
                            scroll = sink::scrollAtCursor, release = sink::hideCursor)
                    }
                    DexTrackpadScreen(
                        monitorSummary = summary,
                        externalDisplayId = extSession.displayId,
                        sessionReady = directSink != null,
                        sceneMouseOnly = !extSession.isWirelessDisplay,
                        sceneMouse = physical,
                        wiredMouseFallback = !extSession.isWirelessDisplay,
                        previewTarget = PhonePreviewTarget(extSession.displayId,geometryHint = PhoneOutputSize(extSession.widthPx,extSession.heightPx)),
                        badgePrefix = if (extSession.isWirelessDisplay) "无线电视" else "外接扩展屏",
                        allowSwitchToLocalDesktop = false,
                        exitButtonLabel = "退出投射",
                        showOverscanControl = true,
                        isWirelessDisplay = extSession.isWirelessDisplay,
                        onMoveCursor = { dx, dy -> directSink?.moveCursorBy(dx, dy) },
                        onSetPrimaryButton = { down -> directSink?.setPrimaryButton(down) },
                        onTapPrimary = { directSink?.tapPrimary() },
                        onScroll = { h, v -> directSink?.scrollAtCursor(h, v) },
                        onSecondaryAction = ::sendBackToFocusedWindow,
                        onSendKeyTap = ::sendKeyTapToFocusedWindow,
                        onCommitTextToFocusedWindow = ::commitTextToFocusedWindow,
                        onSwitchToLocalDesktop = {
                            ExternalTrackpadBridge.getDirectSink()?.closeExternalDesktop()
                            openConsole()
                            finish()
                        },
                        onOpenConsole = ::openConsole,
                        onExitExternal = {
                            ExternalTrackpadBridge.getDirectSink()?.closeExternalDesktop()
                            finish()
                        },
                        onImeBarVisibilityChanged = { trackpadImeBarVisible = it },
                        airMouseSessionKey = ownership.epoch to ownership.sink,
                        openTouchGamepad = ::showTouchGamepad,
                        createAirMouseTarget = {
                            val sink = ownership.sink
                            val epoch = ownership.epoch
                            sink?.let {
                                LocalAirMouseTarget(
                                    valid = { ExternalTrackpadBridge.currentSessionEpoch() == epoch &&
                                        ExternalTrackpadBridge.getDirectSink() === it },
                                    moveCursor = it::moveCursorBy,
                                    button = it::setPrimaryButton,
                                    rightClick = it::tapAirSecondary,
                                    wheel = it::scrollAtCursor,
                                    release = it::hideCursor,
                                )
                            }
                        },
                        onCancelTrackpad = { directSink?.hideCursor() },
                        onMouseSecondary = directSink?.let { it::tapAirSecondary },
                        onTouchSwipeStart = directSink?.let { sink -> {
                            if (ExternalTrackpadBridge.getDirectSink() === sink) {
                                sink.setPrimaryButton(true); true
                            } else false
                        } },
                        onTouchSwipeMove = { dx, dy -> directSink?.moveCursorBy(dx, dy) },
                        onTouchSwipeEnd = { cancelled -> if (cancelled) directSink?.hideCursor() else directSink?.setPrimaryButton(false) },
                    )
                } else {
                    val targetW = remote.width.coerceAtLeast(640)
                    val targetH = remote.height.coerceAtLeast(480)
                    val fps = (remote.fpsX100 / 100).coerceAtLeast(30)
                    val summary = "${remote.peerName.ifBlank { "投屏端" }} · ${targetW}×${targetH} @ ${fps}Hz"

                    val workspace = WorkspaceScene.from(remote)
                    val binder = BridgeClient.currentBinderFast()
                    val route = remember(workspace, binder) {
                        if (workspace == null || binder == null) null else RemoteWorkspaceInput(
                            this@RemoteTrackpadActivity, workspace, binder, { remoteCursorPosState.value },
                        ) { remoteCursorPosState.value = it; BridgeClient.updateRemoteTrackpadCursor(it) }
                    }
                    androidx.compose.runtime.DisposableEffect(route) {
                        workspaceInput = route
                        syncWorkspaceInput()
                        onDispose { route?.setVisible(false); if (workspaceInput === route) workspaceInput = null }
                    }
                    LaunchedEffect(route, grantPhase) { syncWorkspaceInput() }
                    DexTrackpadScreen(
                        monitorSummary = summary,
                        externalDisplayId = remote.desktopDisplayId,
                        sceneMouseOnly = true,
                        sceneMouse = route?.mouse,
                        onKeyboardSurface = { controlSurfaceVisible = it; syncWorkspaceInput() },
                        sessionReady = remote.hasActiveDesktopCast && projectionTargetMatches,
                        previewTarget = if (projectionTargetMatches && remote.hasActiveDesktopCast)
                            PhonePreviewTarget(remote.desktopDisplayId,remote.projectionTrackpadToken,PhoneOutputSize(remote.width,remote.height))
                        else null,
                        touchSwipeCapable = daemonStatus.versionState == io.github.lengsukq.opaldesk.protocol.DaemonVersionState.MATCH,
                        badgePrefix = remote.channelLabel,
                        allowSwitchToLocalDesktop = false,
                        exitButtonLabel = "断开投屏",
                        onMoveCursor = { dx, dy -> moveRemoteCursorBy(dx, dy, targetW, targetH) },
                        onSetPrimaryButton = { down -> setRemotePrimaryButton(down) },
                        onTapPrimary = { tapRemotePrimary() },
                        onScroll = { h, v -> scrollRemoteAtCursor(h, v) },
                        onSecondaryAction = ::sendBackToFocusedWindow,
                        onSendKeyTap = ::sendKeyTapToFocusedWindow,
                        onCommitTextToFocusedWindow = ::commitTextToFocusedWindow,
                        onSwitchToLocalDesktop = { /* Locked while casting */ },
                        onOpenConsole = ::openConsole,
                        onExitExternal = {
                            if (!projectionSession || projectionPort?.matches(BridgeClient.remoteStatusFlow.value) == true) {
                                BridgeClient.disconnectRemoteStreamAsync()
                            }
                            finish()
                        },
                        onImeBarVisibilityChanged = { trackpadImeBarVisible = it },
                        airMouseSessionKey = workspace ?: Triple(remote.desktopDisplayId, remote.peerName, remote.sinkType),
                        openTouchGamepad = ::showTouchGamepad,
                        createAirMouseTarget = if (projectionSession) null else ({
                            val displayId = remote.desktopDisplayId
                            val peer = remote.peerName
                            val channel = remote.sinkType
                            AirMouseRemoteTarget(
                                displayId = displayId,
                                service = BridgeClient.getService(),
                                validSession = {
                                    val current = BridgeClient.remoteStatusFlow.value
                                    current.hasActiveDesktopCast && current.desktopDisplayId == displayId &&
                                        current.peerName == peer && current.sinkType == channel
                                },
                                bounds = {
                                    val current = BridgeClient.remoteStatusFlow.value
                                    current.width.coerceAtLeast(640) to current.height.coerceAtLeast(480)
                                },
                                cursor = { remoteCursorPosState.value },
                                updateCursor = {
                                    remoteCursorPosState.value = it
                                    BridgeClient.updateRemoteTrackpadCursor(it)
                                },
                            )
                        }),
                        onCancelTrackpad = { cancelRemotePrimary(); endRemoteSwipe(true) },
                        onMouseSecondary = ::tapRemoteSecondary,
                        onTouchSwipeStart = ::beginRemoteSwipe,
                        onTouchSwipeMove = { dx, dy -> moveRemoteSwipe(dx, dy, targetW, targetH) },
                        onTouchSwipeEnd = ::endRemoteSwipe,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hostResumed = true
        syncWorkspaceInput()
        ExternalTrackpadBridge.setPhoneTrackpadVisible(true, trackpadCloser)
        OpalLogStore.i("PhoneTrackpad", "resumed directSink=${ExternalTrackpadBridge.getDirectSink() != null}")
        BridgeClient.requestBinder(this)
        Thread({
            val latestRemote = BridgeClient.refreshRemoteStatus()
            BridgeClient.refreshDexImeState()
            val target = ExternalTrackpadPolicy.resolveTrackpadTarget(
                remote = latestRemote,
                session = ExternalTrackpadBridge.sessionFlow.value,
            )
            if (target == TrackpadTargetMode.NONE) {
                runOnUiThread { finish() }
            }
        }, "OpalRemoteTrackpadSync").start()
    }

    override fun onPause() {
        touchGamepadDialog?.dismiss()
        hostResumed = false
        syncWorkspaceInput()
        cancelRemotePrimary()
        endRemoteSwipe(true)
        ExternalTrackpadBridge.setPhoneTrackpadVisible(false, trackpadCloser)
        BridgeClient.updateRemoteTrackpadCursor(null)
        ExternalTrackpadBridge.getDirectSink()?.hideCursor()
        rebindExternalMouseIfNeeded()
        super.onPause()
    }

    override fun onDestroy() {
        workspaceInput?.setVisible(false)
        cancelRemotePrimary()
        endRemoteSwipe(true)
        ExternalTrackpadBridge.setPhoneTrackpadVisible(false, trackpadCloser)
        BridgeClient.updateRemoteTrackpadCursor(null)
        ExternalTrackpadBridge.getDirectSink()?.hideCursor()
        rebindExternalMouseIfNeeded()
        super.onDestroy()
    }

    private fun rebindExternalMouseIfNeeded() {
        val session = ExternalTrackpadBridge.sessionFlow.value
        val activeExtId = session.displayId
        if (activeExtId <= Display.DEFAULT_DISPLAY || session.isRemoteCastDisplay || ExternalInputRescue.owns(activeExtId)) return
        val mode = AppPrefs.getMouseTarget(this)
        if (mode == BridgeProtocol.MouseTarget.EXTERNAL) {
            BridgeClient.setMouseTargetAsync(mode, activeExtId)
        }
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean {
        io.github.lengsukq.opaldesk.external.MouseCrossingController.observe(window, ev)
        return super.dispatchGenericMotionEvent(ev)
    }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        io.github.lengsukq.opaldesk.external.MouseCrossingController.cancelDwell()
        return super.dispatchTouchEvent(ev)
    }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (BridgeClient.tryWakeHostScreenFromKeyEvent(event)) return true
        val physical = WorkspacePeripheralAccess.isExternalKeyboard(event)
        val remoteDesktop = BridgeClient.remoteStatusFlow.value.hasActiveDesktopCast
        val externalKeyboardSource = event.isFromSource(android.view.InputDevice.SOURCE_KEYBOARD) &&
            (event.device?.isExternal == true || (event.deviceId > 0 && event.device == null))
        val forwardImeSwitch = WorkstationKeyDispatcher.shouldForwardImeSwitchToWindow(
            localComposeTextFieldFocused = OpalImeFocusTracker.localComposeTextFieldFocused,
            hostSoftImeVisible = false,
            isPhysicalKeyEvent = WorkstationKeyDispatcher.isPhysicalKeyboardEvent(event),
        )
        val directWired = ExternalTrackpadPolicy.resolveTrackpadTarget(
            BridgeClient.remoteStatusFlow.value, ExternalTrackpadBridge.sessionFlow.value,
        ) == TrackpadTargetMode.PHYSICAL_DIRECT_EXTENDED
        if ((remoteDesktop || workspaceInput != null || !directWired) && externalKeyboardSource) {
            // A physical key sequence (including its shortcut release) must remain with this
            // visible authenticated scene. A removed/unknown device never falls through.
            if (physical && hasWindowFocus() && window.decorView.display?.displayId == Display.DEFAULT_DISPLAY &&
                !OpalImeFocusTracker.localComposeTextFieldFocused) {
                if (workspaceInput?.canForwardKey() == true &&
                    WorkstationKeyDispatcher.consumeDuplicateMouseBackKey(event)) return true
                if (workspaceInput?.forwardKey(event, forwardImeSwitch) == true) return true
            }
            return super.dispatchKeyEvent(event)
        }
        // The existing direct-extended wired keyboard path is unchanged by workspace following.
        if (WorkstationKeyDispatcher.consumeDuplicateMouseBackKey(event)) return true
        if (WorkstationKeyDispatcher.handleGlobalShortcut(event)) return true
        if (OpalImeFocusTracker.localComposeTextFieldFocused) return super.dispatchKeyEvent(event)
        if (projectionInputCurrent() &&
            WorkstationKeyDispatcher.forwardToFocusedWindow(event, forwardImeSwitch = forwardImeSwitch)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun moveRemoteCursorBy(dx: Float, dy: Float, dispW: Int, dispH: Int) {
        val cur = remoteCursorPosState.value
        val (nx, ny) = ExternalTrackpadPolicy.clampCursorPosition(cur.x + dx, cur.y + dy, dispW, dispH)
        val next = Offset(nx, ny)
        remoteCursorPosState.value = next
        BridgeClient.updateRemoteTrackpadCursor(next)
        if (isRemotePrimaryPressed) {
            sendRemoteTrackpad(
                action = MotionEvent.ACTION_MOVE,
                x = nx,
                y = ny,
                buttonState = MotionEvent.BUTTON_PRIMARY,
            )
        } else {
            sendRemoteTrackpad(
                action = MotionEvent.ACTION_HOVER_MOVE,
                x = nx,
                y = ny,
                buttonState = 0,
            )
        }
    }

    private fun setRemotePrimaryButton(pressed: Boolean) {
        if (pressed && mainHandler.hasCallbacks(remoteTapRelease)) {
            // A new hold must not inherit the previous tap's scheduled release.
            mainHandler.removeCallbacks(remoteTapRelease)
            setRemotePrimaryButton(false)
        }
        val pos = remoteCursorPosState.value
        if (pressed && !isRemotePrimaryPressed) {
            isRemotePrimaryPressed = true
            sendRemoteTrackpad(
                action = MotionEvent.ACTION_DOWN,
                x = pos.x,
                y = pos.y,
                buttonState = MotionEvent.BUTTON_PRIMARY,
            )
        } else if (!pressed && isRemotePrimaryPressed) {
            isRemotePrimaryPressed = false
            sendRemoteTrackpad(
                action = MotionEvent.ACTION_UP,
                x = pos.x,
                y = pos.y,
                buttonState = 0,
            )
        }
    }

    private fun tapRemotePrimary() {
        if (mainHandler.hasCallbacks(remoteTapRelease)) {
            mainHandler.removeCallbacks(remoteTapRelease)
            setRemotePrimaryButton(false)
        } else {
            cancelRemotePrimary()
        }
        val pos = remoteCursorPosState.value
        isRemotePrimaryPressed = true
        sendRemoteTrackpad(
            action = MotionEvent.ACTION_DOWN,
            x = pos.x,
            y = pos.y,
            buttonState = MotionEvent.BUTTON_PRIMARY,
        )
        mainHandler.postDelayed(remoteTapRelease, 20L)
    }

    private val remoteTapRelease = Runnable { setRemotePrimaryButton(false) }

    private fun cancelRemotePrimary() {
        mainHandler.removeCallbacks(remoteTapRelease)
        if (!isRemotePrimaryPressed) return
        isRemotePrimaryPressed = false
        val pos = remoteCursorPosState.value
        sendRemoteTrackpad(
            action = MotionEvent.ACTION_CANCEL, x = pos.x, y = pos.y, buttonState = 0)
    }

    private fun tapRemoteSecondary() {
        if (isRemotePrimaryPressed && !mainHandler.hasCallbacks(remoteTapRelease)) return
        if (mainHandler.hasCallbacks(remoteTapRelease)) {
            mainHandler.removeCallbacks(remoteTapRelease)
            setRemotePrimaryButton(false)
        }
        val pos = remoteCursorPosState.value
        sendRemoteTrackpad(MotionEvent.ACTION_DOWN, pos.x, pos.y, buttonState = MotionEvent.BUTTON_SECONDARY)
        sendRemoteTrackpad(MotionEvent.ACTION_UP, pos.x, pos.y, buttonState = 0)
    }

    private var remoteSwipe: RemoteTrackpadSwipe? = null

    private fun beginRemoteSwipe(): Boolean {
        if (remoteSwipe != null || projectionSwipe) return false
        if (mainHandler.hasCallbacks(remoteTapRelease)) {
            mainHandler.removeCallbacks(remoteTapRelease)
            setRemotePrimaryButton(false)
        }
        if (isRemotePrimaryPressed) return false
        if (projectionSession) {
            val port = projectionPort?.takeIf { it.matches(BridgeClient.remoteStatusFlow.value) } ?: return false
            projectionSwipe = true
            port.send(MotionEvent.ACTION_DOWN, remoteCursorPosState.value, buttons = BridgeProtocol.TRACKPAD_TOUCH_SWIPE)
            return true
        }
        val next = RemoteTrackpadSwipe.create() ?: return false
        remoteSwipe = next
        next.send(MotionEvent.ACTION_DOWN, remoteCursorPosState.value)
        return true
    }

    private fun moveRemoteSwipe(dx: Float, dy: Float, dispW: Int, dispH: Int) {
        val swipe = remoteSwipe
        if (!projectionSwipe && swipe == null) return
        if (swipe != null && !swipe.isCurrent()) { endRemoteSwipe(true); return }
        val cur = remoteCursorPosState.value
        val (x,y) = ExternalTrackpadPolicy.clampCursorPosition(cur.x + dx, cur.y + dy, dispW, dispH)
        val next = Offset(x,y)
        remoteCursorPosState.value = next
        BridgeClient.updateRemoteTrackpadCursor(next)
        if (projectionSwipe) projectionPort?.send(MotionEvent.ACTION_MOVE, next)
        else swipe?.send(MotionEvent.ACTION_MOVE, next)
    }

    private fun endRemoteSwipe(cancelled: Boolean) {
        if (projectionSwipe) {
            projectionSwipe = false
            projectionPort?.send(if (cancelled) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, remoteCursorPosState.value)
            return
        }
        val swipe = remoteSwipe ?: return
        remoteSwipe = null
        swipe.send(if (cancelled) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, remoteCursorPosState.value)
    }

    private fun sendRemoteTrackpad(action: Int, x: Float, y: Float,
                                   hScroll: Float = 0f, vScroll: Float = 0f, buttonState: Int = 0) {
        if (projectionSession) projectionPort?.send(action, Offset(x, y), hScroll, vScroll, buttonState)
        else BridgeClient.injectRemoteTrackpadOneway(action, x, y, hScroll, vScroll, buttonState)
    }

    private fun scrollRemoteAtCursor(hScroll: Float, vScroll: Float) {
        val pos = remoteCursorPosState.value
        sendRemoteTrackpad(
            action = MotionEvent.ACTION_SCROLL,
            x = pos.x,
            y = pos.y,
            hScroll = hScroll,
            vScroll = vScroll,
            buttonState = 0,
        )
    }

    private fun projectionInputCurrent() =
        !projectionSession || projectionPort?.matches(BridgeClient.remoteStatusFlow.value) == true

    private fun sendBackToFocusedWindow() {
        if (!projectionInputCurrent()) return
        val target = ExternalTrackpadPolicy.resolveTrackpadTarget(
            BridgeClient.remoteStatusFlow.value, ExternalTrackpadBridge.sessionFlow.value,
        )
        if (target == TrackpadTargetMode.PHYSICAL_DIRECT_EXTENDED) {
            // The owning renderer handles its modal first, then normal window Back.
            ExternalTrackpadBridge.getDirectSink()?.sendBack()
            return
        }
        val focused = BridgeClient.sceneFlow.value.focusedWindow
        if (focused != null && !focused.isMinimized) {
            BridgeClient.sendWindowActionAsync(focused.windowId, BridgeProtocol.WinAction.SEND_BACK)
        }
    }

    private fun sendKeyTapToFocusedWindow(keyCode: Int, metaState: Int) {
        if (!projectionInputCurrent()) return
        val focused = BridgeClient.sceneFlow.value.focusedWindow ?: return
        if (focused.isMinimized) return
        BridgeClient.injectWindowKeyAsync(focused.windowId, KeyEvent.ACTION_DOWN, keyCode, metaState)
        BridgeClient.injectWindowKeyAsync(focused.windowId, KeyEvent.ACTION_UP, keyCode, metaState)
    }

    private fun commitTextToFocusedWindow(text: String) {
        if (!projectionInputCurrent()) return
        WorkstationKeyDispatcher.commitTextToFocusedWindow(this, text)
    }

    private fun openConsole() {
        openConsoleOnPrimaryDisplay(this)
    }
}
