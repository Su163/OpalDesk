package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.gamepad.GamepadDesktopInput
import io.github.lengsukq.opaldesk.settings.settingsCaptionOwnsBack
import android.content.Context
import android.content.Intent
import io.github.lengsukq.opaldesk.compositor.systemAllowsPlaybackRotation
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.DisplayAndInputPrefs
import io.github.lengsukq.opaldesk.prefs.LocalDesktopOrientation
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.external.LocalCanvasFrame
import android.os.Bundle
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import io.github.lengsukq.opaldesk.service.DisplayLaunchHelper
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import io.github.lengsukq.opaldesk.external.ExternalPointerDispatcher
import io.github.lengsukq.opaldesk.external.HardwareMouseDetectingFrameLayout
import io.github.lengsukq.opaldesk.prefs.MousePointerPrefs
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.launch
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.lengsukq.opaldesk.compositor.DesktopMouseCancelRelay
import io.github.lengsukq.opaldesk.compositor.OpalCompositorWorkspace
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge
import io.github.lengsukq.opaldesk.wallpaper.WallpaperPickerHandler
import io.github.lengsukq.opaldesk.prefs.OpalLocalePolicy
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.ui.NativeImeBridgeHost
import io.github.lengsukq.opaldesk.ui.OpalImeFocusTracker
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.OpalTheme
import io.github.lengsukq.opaldesk.compositor.dispatchCanvasAndWorkspaceShortcut
import io.github.lengsukq.opaldesk.ui.WorkstationKeyDispatcher
import io.github.lengsukq.opaldesk.ui.liquidGlassSurface
import io.github.lengsukq.opaldesk.ui.rememberNativeImeHostController
import io.github.lengsukq.opaldesk.l10n.packString

/**
 * Primary on-device Fullscreen Immersive Multi-Window Workstation Host (Display 0).
 *
 * Hosts [OpalCompositorWorkspace] at native display refresh rate (60–144Hz), eliminates
 * `SYSTEM_ALERT_WINDOW` split-brain overlays, and routes physical keyboard shortcuts
 * (`Alt+Tab`, `Alt+2/3/4/G` tiling, `Ctrl+W`, `Back`, and typing) into the active `VirtualDisplay` window session.
 */
class DesktopActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(OpalLocalePolicy.wrapContext(newBase))
    }

    internal var landscapeShortcut by mutableStateOf(false)
        private set

    internal fun clearLandscapeShortcut() {
        landscapeShortcut = false
        intent?.removeExtra(EXTRA_FORCE_LANDSCAPE)
    }

    private fun updateHostOrientation(orientation: Int) {
        if (ownsDesktopSession && DesktopSessionCoordinator.canEnterLocal() && requestedOrientation != orientation) {
            requestedOrientation = orientation
        }
    }

    companion object {
        const val EXTRA_FORCE_LANDSCAPE = "force_landscape"
        const val EXTRA_WORKSPACE_MODE = "workspace_mode"
    }

    private var launchSequence = 0L
    private var workspaceLaunchRequest by mutableStateOf<io.github.lengsukq.opaldesk.compositor.WorkspaceLaunchRequest?>(null)

    private fun acceptWorkspaceLaunch(fresh: Intent?): Boolean {
        val sequence = ++launchSequence
        workspaceLaunchRequest = if (fresh?.hasExtra(HomeWorkspaceLaunch.EXTRA) == true) {
            HomeWorkspaceLaunch.consume(sequence, fresh.getStringExtra(HomeWorkspaceLaunch.EXTRA)) ?: return false
        } else {
            io.github.lengsukq.opaldesk.compositor.WorkspaceLaunchRequest(
                sequence, io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode.parse(
                    fresh?.getStringExtra(EXTRA_WORKSPACE_MODE)), allowAutomatic = fresh != null)
        }
        return true
    }

    private var mouseRoot: HardwareMouseDetectingFrameLayout? = null
    private var desktopComposeView: ComposeView? = null
    private var gamepadView: android.view.View? = null
    private val gamepadInput by lazy {
        GamepadDesktopInput(this, { gamepadView }) {
            ownsDesktopSession && DesktopSessionCoordinator.canEnterLocal() &&
                DesktopSessionCoordinator.ownsCurrentDaemon(this)
        }.withGrant { DesktopSessionCoordinator.renderGrant(this) }
    }
    private var ownsDesktopSession = false
    private var launchStart = 0L
    private var imeVisible by mutableStateOf(false)
    private var localOverlayNeedsFocus by mutableStateOf(false)
    private var activeImeController: io.github.lengsukq.opaldesk.ui.NativeImeHostController? = null
    private var composingText by mutableStateOf("")

    private val wallpaperPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        WallpaperPickerHandler.handle(this, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.containsKey(EXTRA_FORCE_LANDSCAPE) == true) {
            intent?.putExtra(EXTRA_FORCE_LANDSCAPE, savedInstanceState.getBoolean(EXTRA_FORCE_LANDSCAPE))
        }
        OpalLogStore.init(applicationContext)
        val currentDisplayId = display?.displayId
            ?: Display.DEFAULT_DISPLAY
        OpalLogStore.i("Desktop", "DesktopActivity.onCreate displayId=$currentDisplayId")
        val fresh = intent?.takeIf { savedInstanceState == null &&
            (it.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0 }
        launchStart = DesktopSessionCoordinator.arriveAtDesktop(DesktopStartTarget.LOCAL, fresh)
        if (launchStart < 0L) { finish(); return }
        if (!acceptWorkspaceLaunch(fresh)) {
            DesktopSessionCoordinator.finishDesktopStart(DesktopStartTarget.LOCAL, launchStart)
            android.widget.Toast.makeText(this, R.string.workspace_restore_incomplete, android.widget.Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        if (currentDisplayId > Display.DEFAULT_DISPLAY) {
            DesktopSessionCoordinator.finishDesktopStart(DesktopStartTarget.LOCAL, launchStart)
            val extIntent = Intent(this, ExternalDesktopActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("targetDisplayId", currentDisplayId)
                fresh?.getStringExtra(EXTRA_WORKSPACE_MODE)?.let { putExtra(EXTRA_WORKSPACE_MODE, it) }
            }
            DisplayLaunchHelper.launchOnDisplay(this, extIntent, currentDisplayId)
            finish()
            return
        }
        if (BridgeClient.currentBinderFast() == null || DesktopSessionCoordinator.phase.value == DesktopSessionPhase.STOPPING) {
            lifecycleScope.launch {
                if (!DesktopSessionCoordinator.awaitBinderAndDrain(this@DesktopActivity)) {
                    if (!isFinishing && !isDestroyed) finish()
                    return@launch
                }
                if (isFinishing || isDestroyed) return@launch
                initializeDesktop()
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) resumeDesktop()
            }
        } else initializeDesktop()
    }

    private fun initializeDesktop() {
        if (!DesktopSessionCoordinator.isDesktopStartCurrent(DesktopStartTarget.LOCAL, launchStart)) { finish(); return }
        // A stale Binder is reachable, but the IPC gate rejects every session claim.
        if (BridgeClient.statusFlow.value.restartRequired) {
            startActivity(MainActivity.createLaunchIntent(this, bypassAutoEnterDex = true, openActivation = true))
            finish()
            return
        }
        if (DesktopSessionCoordinator.resumeLocalFallback(this)) {
            finish()
            return
        }
        if (!DesktopSessionCoordinator.claimLocal(this)) {
            Toast.makeText(this, packString(R.string.toast_cast_locks_local_desktop), Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        ownsDesktopSession = true
        DesktopSessionCoordinator.finishDesktopStart(DesktopStartTarget.LOCAL, launchStart)
        AppPrefs.hydrateFlows(this)
        landscapeShortcut = intent?.getBooleanExtra(EXTRA_FORCE_LANDSCAPE, false) == true
        val initialDirection = if (landscapeShortcut) LocalDesktopOrientation.LANDSCAPE else DisplayAndInputPrefs.localDesktopOrientation.value
        updateHostOrientation(initialDirection.requested())
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        BridgeService.sUserStopping = false
        BridgeService.ensureStarted(this)
        BridgeClient.requestBinder(this)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (io.github.lengsukq.opaldesk.compositor.CanvasShortcutBridge.systemBack(window.decorView)) return
                    WorkstationKeyDispatcher.handleDesktopBack(
                        hostSoftImeVisible = imeVisible,
                        onHideHostSoftIme = { activeImeController?.hideKeyboard() },
                    )
                }
            },
        )

        val composeView = ComposeView(this)
        gamepadView = composeView
        desktopComposeView = composeView
        val pointer = ExternalPointerDispatcher(
            resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels,
            targetViewProvider = { composeView },
        )
        ProfileConfigStore.hydrate(this)
        val localViewport = LocalCanvasFrame(this, composeView).apply {
            bind(ProfileConfigStore.stateFlow.value.activeSavedSlot.takeIf { it.isLocalOnlySlot }?.localCanvasResolution)
        }
        val root = HardwareMouseDetectingFrameLayout(this,
            shouldSuppressSystemPointerIcon = { pointer.showVirtualCursorState.value },
            onHardwareMouseSeen = { pointer.hideCursor() },
        ).apply {
            addView(localViewport, android.widget.FrameLayout.LayoutParams(-1, -1))
            bindPrecisionPointer(pointer, { composeView }) {
                DesktopSessionCoordinator.canEnterLocal()
            }
        }
        mouseRoot = root
        composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        composeView.setContent {
            OpalTheme {
                val profiles by ProfileConfigStore.stateFlow.collectAsState()
                val localSpec = profiles.activeSavedSlot.takeIf { it.isLocalOnlySlot }?.localCanvasResolution
                LaunchedEffect(localSpec) { localViewport.bind(localSpec) }
                val imeController = rememberNativeImeHostController()
                activeImeController = imeController
                val imePendingShow by imeController.pendingShowFlow.collectAsState()
                val status by BridgeClient.statusFlow.collectAsState()
                val imeState by BridgeClient.imeStateFlow.collectAsState()
                val imeRequest by BridgeClient.imeBridgeRequestFlow.collectAsState()
                val scene by BridgeClient.sceneFlow.collectAsState()
                val remote by BridgeClient.remoteStatusFlow.collectAsState()
                // Only the local desktop Activity can rotate. External and remote
                // renderers keep their canvas and use a fitted app window instead.
                val directionWindow = scene.focusedWindow?.takeIf {
                    it.isLive && !it.isMinimized && (it.isFullscreen || it.isMaximized)
                }
                val playbackDirection = if (status.connected && status.followAppOrientation && !remote.connected)
                    directionWindow?.appOrientationDirection ?: 0 else 0
                val preference by DisplayAndInputPrefs.localDesktopOrientation.collectAsState()
                val mode = if (landscapeShortcut) LocalDesktopOrientation.LANDSCAPE else preference
                val systemAutoRotation = systemAllowsPlaybackRotation(mode == LocalDesktopOrientation.SYSTEM && playbackDirection != 0)
                val hostOrientation = mode.requested(playbackDirection, systemAutoRotation)
                LaunchedEffect(hostOrientation) { updateHostOrientation(hostOrientation) }
                val pointerConfig by MousePointerPrefs.config.collectAsState()
                val externalSession by ExternalTrackpadBridge.sessionFlow.collectAsState()
                val virtualPointerVisible = pointer.showVirtualCursorState.value
                LaunchedEffect(virtualPointerVisible) {
                    root.syncSystemPointerIcon()
                }
                LaunchedEffect(pointerConfig.precision, remote.connected, externalSession.mode) {
                    root.refreshPrecisionPointer()
                }
                LaunchedEffect(status.connected, pointerConfig.nativeSpeed) {
                    if (status.connected) BridgeClient.setPointerSpeedAsync(pointerConfig.nativeSpeed)
                }
                val localTextFieldFocused by OpalImeFocusTracker.localComposeTextFieldFocusedFlow.collectAsState()
                val focusedLiveDisplayId = scene.focusedWindow
                    ?.takeIf { !it.isMinimized && it.isLive }
                    ?.displayId ?: -1
                val desktopFocusFlags = WorkstationKeyDispatcher.resolveCompositorWindowFocusFlags(
                    focusedWindowDisplayId = focusedLiveDisplayId,
                    windowLocalImeActive = imeState.bridgeImeActive ||
                        imeState.effectiveWindowImePolicy == BridgeProtocol.DisplayImePolicy.LOCAL,
                    localOverlayNeedsFocus = localOverlayNeedsFocus,
                    localTextFieldFocused = localTextFieldFocused,
                    hostSoftImeVisible = imeVisible || imePendingShow,
                    isForegroundActivityWindow = true,
                )
                LaunchedEffect(desktopFocusFlags) {
                    WorkstationKeyDispatcher.applyCompositorWindowFocusFlags(window, desktopFocusFlags)
                }
                var lastHandledImeSeq by remember {
                    mutableLongStateOf(BridgeClient.imeBridgeRequestFlow.value?.seq ?: 0L)
                }

                // Sync host panel refresh rate with the user's targetFps so LTPO displays don't stay throttled at 60Hz
                LaunchedEffect(status.targetFps) {
                    applyPreferredDisplayRefreshRate(status.targetFps)
                }

                // Revoke the local workspace when another session takes ownership.
                LaunchedEffect(remote, externalSession) {
                    if (!DesktopSessionCoordinator.canEnterLocal(remote)) {
                        finish()
                    }
                }

                LaunchedEffect(imeRequest?.seq) {
                    val req = imeRequest ?: return@LaunchedEffect
                    if (req.seq <= lastHandledImeSeq) return@LaunchedEffect
                    lastHandledImeSeq = req.seq
                    if (req.show) {
                        val activeLocally = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                            DesktopSessionCoordinator.canEnterLocal()
                        val focused = BridgeClient.sceneFlow.value.focusedWindow
                        if (activeLocally &&
                            focused != null && !focused.isMinimized &&
                            (req.windowId <= 0 || req.windowId == focused.windowId) &&
                            !OpalImeFocusTracker.localComposeTextFieldFocused
                        ) {
                            imeController.showKeyboard(req.inputType)
                        }
                    } else if (imeVisible) {
                        imeController.hideKeyboard()
                    }
                }

                LaunchedEffect(scene.focusedWindow?.windowId, scene.focusedWindow?.isMinimized) {
                    val focused = scene.focusedWindow
                    if (focused == null || focused.isMinimized) {
                        if (imeVisible && !OpalImeFocusTracker.localComposeTextFieldFocused) {
                            imeController.hideKeyboard()
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    NativeImeBridgeHost(
                        controller = imeController,
                        hostWindow = window,
                        onSendKey = { action, keyCode, meta ->
                            val focused = BridgeClient.sceneFlow.value.focusedWindow
                            if (focused != null && !focused.isMinimized) {
                                BridgeClient.injectWindowKeyAsync(focused.windowId, action, keyCode, meta)
                            }
                        },
                        onCommitText = { txt ->
                            WorkstationKeyDispatcher.commitTextToFocusedWindow(this@DesktopActivity, txt)
                        },
                        onComposingChanged = { composingText = it },
                        onImeVisibilityChanged = { vis ->
                            imeVisible = vis
                            if (!vis) composingText = ""
                        },
                        modifier = Modifier.align(Alignment.BottomStart),
                    )
                    OpalCompositorWorkspace(
                        renderGrant = DesktopSessionCoordinator.renderGrant(this@DesktopActivity),
                        isExternalMonitor = false,
                        launchRequest = workspaceLaunchRequest,
                        virtualCursorPosition = { if (pointer.showVirtualCursorState.value) pointer.cursorPosState.value else null },
                        imeActive = imeVisible,
                        onToggleSoftKeyboard = { imeController.toggleKeyboard(imeVisible) },
                        onLocalOverlayNeedsFocusChanged = { localOverlayNeedsFocus = it },
                        onPickCustomWallpaper = { WallpaperPickerHandler.launch(this@DesktopActivity, wallpaperPicker) },
                        onOpenConsole = ::openConsole,
                        onOpenConsoleSection = { tab, sectionKey -> openConsoleSection(tab, sectionKey) },
                        onExitDesktop = { finish() },
                    )
                    if (composingText.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .imePadding()
                                .padding(bottom = 12.dp)
                                .liquidGlassSurface(
                                    shape = CircleShape,
                                    fill = OpalPalette.LiquidPopoverFill,
                                    rim = OpalPalette.LiquidGlassRim,
                                    elevation = 16.dp,
                                )
                                .padding(horizontal = 16.dp, vertical = 7.dp),
                        ) {
                            OpalText(
                                text = composingText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = OpalPalette.AccentBlue,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        setContentView(root)
        applyImmersiveFullscreen()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!ownsDesktopSession) return
        if (!DesktopSessionCoordinator.canEnterLocal()) {
            finish()
            return
        }
        // Reopening an active desktop is not a new mode launch, including mode-specific tiles.
        landscapeShortcut = intent.getBooleanExtra(EXTRA_FORCE_LANDSCAPE, false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (ownsDesktopSession) outState.putBoolean(EXTRA_FORCE_LANDSCAPE, landscapeShortcut)
    }

    override fun onStart() {
        super.onStart()
        if (ownsDesktopSession && DesktopSessionCoordinator.canEnterLocal()) {
            BridgeClient.setLocalDesktopMousePinAsync(true)
            BridgeClient.setDexImeSessionActive("local_desktop", true)
        }
    }

    override fun onResume() {
        super.onResume()
        resumeDesktop()
    }

    private fun resumeDesktop() {
        if (!ownsDesktopSession) return
        if (!DesktopSessionCoordinator.canEnterLocal()) {
            Toast.makeText(this, R.string.toast_cast_locks_local_desktop, Toast.LENGTH_SHORT).show()
            BridgeClient.setLocalDesktopMousePinAsync(false)
            BridgeClient.setDexImeSessionActive("local_desktop", false)
            finish()
            return
        }
        applyImmersiveFullscreen()
        applyPreferredDisplayRefreshRate(BridgeClient.statusFlow.value.targetFps)
        BridgeClient.requestBinder(this)
        io.github.lengsukq.opaldesk.notifications.OpalMediaSessionMonitor.ensureStartedIfPermitted(this)
        BridgeClient.setLocalDesktopMousePinAsync(true)
        BridgeClient.setDexImeSessionActive("local_desktop", true)
        Thread({
            BridgeClient.refreshStatus()
            BridgeClient.refreshSceneSnapshot()
            BridgeClient.refreshDexImeState()
            BridgeClient.fetchInputBindingsAsync()
            val r = BridgeClient.refreshRemoteStatus()
            if (!DesktopSessionCoordinator.canEnterLocal(r)) {
                runOnUiThread {
                    BridgeClient.setLocalDesktopMousePinAsync(false)
                    BridgeClient.setDexImeSessionActive("local_desktop", false)
                    finish()
                }
            }
        }, "OpalDesktopSync").start()
    }

    override fun onPause() {
        gamepadInput.reset()
        if (!ownsDesktopSession) {
            super.onPause()
            return
        }
        mouseRoot?.releasePrecisionPointer()
        // Release Display 0 mouse/keyboard pinning as soon as another system window (e.g. OEM
        // sidebar floating window) takes focus over DesktopActivity, so Display 0 retains its hardware keyboard.
        if (DesktopSessionCoordinator.ownsCurrentDaemon(this)) BridgeClient.setLocalDesktopMousePinAsync(false)
        super.onPause()
    }

    override fun onStop() {
        if (!ownsDesktopSession) {
            super.onStop()
            return
        }
        WorkstationKeyDispatcher.clearKeyOwners()
        if (DesktopSessionCoordinator.ownsCurrentDaemon(this)) {
            BridgeClient.releaseLocalInputAsync()
            BridgeClient.setLocalDesktopMousePinAsync(false)
            BridgeClient.setDexImeSessionActive("local_desktop", false)
        }
        super.onStop()
    }

    override fun onDestroy() {
        DesktopSessionCoordinator.finishDesktopStart(DesktopStartTarget.LOCAL, launchStart)
        if (!ownsDesktopSession) {
            super.onDestroy()
            return
        }
        desktopComposeView?.disposeComposition()
        desktopComposeView = null
        mouseRoot?.releasePrecisionPointer()
        mouseRoot = null
        if (DesktopSessionCoordinator.ownsCurrentDaemon(this)) {
            BridgeClient.setLocalDesktopMousePinAsync(false)
            BridgeClient.setDexImeSessionActive("local_desktop", false)
            if (BridgeClient.statusFlow.value.hostScreenOff) BridgeClient.setHostScreenPowerAsync(true, HostScreenPowerSource.LOCAL_DESKTOP_EXIT)
        }
        super.onDestroy()
        DesktopSessionCoordinator.release(this)
        ownsDesktopSession = false
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        BridgeClient.onTrimMemory(level)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) gamepadInput.reset()
        if (!ownsDesktopSession) return
        if (!hasFocus && DesktopSessionCoordinator.ownsCurrentDaemon(this)) {
            WorkstationKeyDispatcher.clearKeyOwners()
            // A focused app on an isolated display can take WM focus while this
            // desktop still receives touch. Do not cancel its in-flight gesture.
            BridgeClient.releaseLocalInputAsync(keysOnly = true)
        }
        if (hasFocus) applyImmersiveFullscreen()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!ownsDesktopSession || !DesktopSessionCoordinator.canEnterLocal()) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN)
            io.github.lengsukq.opaldesk.compositor.WorkspaceMemoryExit.input(DesktopSessionCoordinator.renderGrant(this))
        if (BridgeClient.tryWakeHostScreenFromKeyEvent(event)) return true
        if (gamepadInput.key(event)) return true
        if (WorkstationKeyDispatcher.consumeDuplicateMouseBackKey(event)) return true
        if (dispatchCanvasAndWorkspaceShortcut(window.decorView, event)) return true
        if (window.settingsCaptionOwnsBack(event)) return super.dispatchKeyEvent(event)

        val isPhysicalKey = WorkstationKeyDispatcher.isPhysicalKeyboardEvent(event)
        val forwardImeSwitch = WorkstationKeyDispatcher.shouldForwardImeSwitchToWindow(
            localComposeTextFieldFocused = OpalImeFocusTracker.localComposeTextFieldFocused,
            hostSoftImeVisible = imeVisible,
            isPhysicalKeyEvent = isPhysicalKey,
        )

        // When a physical keyboard is typing directly into a managed VirtualDisplay window (with
        // DISPLAY_IME_POLICY_LOCAL), forward Ctrl+Space / Shift+Space / LanguageSwitch directly to
        // the window so its local CJK IME toggles cleanly instead of hijacking Display 0 focus.
        if (WorkstationKeyDispatcher.isImeSwitchShortcut(event.keyCode, event.metaState)) {
            if (forwardImeSwitch && WorkstationKeyDispatcher.forwardToFocusedWindow(event, forwardImeSwitch = true)) {
                return true
            }
            if (event.action == KeyEvent.ACTION_DOWN && !imeVisible && !OpalImeFocusTracker.localComposeTextFieldFocused && !isPhysicalKey) {
                val focused = BridgeClient.sceneFlow.value.focusedWindow
                if (focused != null && !focused.isMinimized) activeImeController?.showKeyboard()
            }
            return super.dispatchKeyEvent(event)
        }

        // Keep all keystrokes (both ACTION_DOWN and ACTION_UP) inside focused local Compose text boxes
        // so unconsumed ACTION_UP events from BasicTextField never fall through to background windows.
        if (OpalImeFocusTracker.localComposeTextFieldFocused) {
            if (super.dispatchKeyEvent(event)) return true
            if (event.keyCode == KeyEvent.KEYCODE_BACK && WorkstationKeyDispatcher.hasActiveLocalOverlay()) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    WorkstationKeyDispatcher.dismissActiveLocalOverlay()
                }
                return true
            }
            return false
        }

        if (imeVisible && super.dispatchKeyEvent(event)) {
            return true
        }

        if (event.keyCode == KeyEvent.KEYCODE_BACK && WorkstationKeyDispatcher.hasActiveLocalOverlay()) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                WorkstationKeyDispatcher.dismissActiveLocalOverlay()
            }
            return true
        }

        // Forward physical/external keyboard keystrokes directly to the focused VirtualDisplay session
        // BEFORE super.dispatchKeyEvent can swallow Space/Enter/Tab/Arrows for Compose focus traversal
        if (WorkstationKeyDispatcher.forwardToFocusedWindow(event, forwardImeSwitch = forwardImeSwitch)) {
            return true
        }

        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                WorkstationKeyDispatcher.handleDesktopBack(
                    hostSoftImeVisible = imeVisible,
                    onHideHostSoftIme = { activeImeController?.hideKeyboard() },
                )
            }
            return true
        }

        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent?): Boolean {
        if (io.github.lengsukq.opaldesk.compositor.cancelPrimaryMouseChord(ev) { dispatchTouchEvent(it) }) return true
        if (gamepadInput.motion(ev)) return true
        if (ev != null && io.github.lengsukq.opaldesk.compositor.CanvasScrollBridge.handle(window.decorView, ev)) return true
        io.github.lengsukq.opaldesk.input.WindowMouseLifecycleDiagnostics.host(ev)
        if (super.dispatchGenericMotionEvent(ev)) return true
        return io.github.lengsukq.opaldesk.input.LocalInputBindingExecutor.dispatchDesktopFallbackMouseGenericMotion(ev)
    }

    private val mouseCancelRelay = DesktopMouseCancelRelay()

    override fun dispatchTouchEvent(ev: android.view.MotionEvent?): Boolean {
        gamepadInput.yieldTouchMapping(ev)
        io.github.lengsukq.opaldesk.input.WindowMouseLifecycleDiagnostics.host(ev)
        if (ev != null && io.github.lengsukq.opaldesk.compositor.CanvasPinchBridge.intercept(window.decorView, ev) { super.dispatchTouchEvent(it) }) return true
        try {
            if (mouseCancelRelay.dispatch(ev) { super.dispatchTouchEvent(ev) }) return true
        } catch (e: IllegalStateException) {
            if (!io.github.lengsukq.opaldesk.service.DesktopTouchFailurePolicy.isUnsupportedFreeformToggle(e)) throw e
            // Some Android 12 desktop ROMs show a system caption even though
            // this Activity cannot toggle freeform. Consume only that failed tap.
            OpalLogStore.w("Desktop", "Ignored unsupported system freeform caption toggle")
            return true
        }
        return io.github.lengsukq.opaldesk.input.LocalInputBindingExecutor.shouldConsumeDesktopFallbackMouseTouch(ev)
    }

    private fun openConsole() {
        startActivity(
            MainActivity.createLaunchIntent(this, fromDesktop = true),
        )
    }

    private fun openConsoleSection(tabIndex: Int, sectionKey: String) {
        startActivity(
            MainActivity.createLaunchIntent(
                ctx = this,
                fromDesktop = true,
                focusTab = tabIndex,
                focusSectionKey = sectionKey,
            ),
        )
    }

    private fun applyPreferredDisplayRefreshRate(targetFps: Int) {
        val lp = window.attributes
        if (targetFps <= 0) {
            // Auto mode: let Android's native LTPO / VRR scheduler ramp up to peak Hz during
            // touch/scroll/stylus activity and drop down on static reading screens to save battery.
            if (lp.preferredDisplayModeId != 0 || lp.preferredRefreshRate != 0f) {
                lp.preferredDisplayModeId = 0
                lp.preferredRefreshRate = 0f
                window.attributes = lp
            }
            return
        }
        val disp = display ?: return
        val cur = disp.mode ?: return
        val supported = disp.supportedModes ?: return
        val candidates = supported.map {
            io.github.lengsukq.opaldesk.external.ExternalDisplayPolicy.DisplayModeCandidate(
                modeId = it.modeId,
                width = it.physicalWidth,
                height = it.physicalHeight,
                refreshRate = it.refreshRate,
            )
        }
        val chosen = io.github.lengsukq.opaldesk.external.ExternalDisplayPolicy.selectDisplayModeForTargetFps(
            modes = candidates,
            currentWidth = cur.physicalWidth,
            currentHeight = cur.physicalHeight,
            targetFps = targetFps,
        ) ?: return
        if (lp.preferredDisplayModeId != chosen.modeId || kotlin.math.abs(lp.preferredRefreshRate - chosen.refreshRate) > 0.5f) {
            lp.preferredDisplayModeId = chosen.modeId
            lp.preferredRefreshRate = chosen.refreshRate
            window.attributes = lp
        }
    }

    private fun applyImmersiveFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val decor = window.decorView
        WindowCompat.getInsetsController(window, decor).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}
