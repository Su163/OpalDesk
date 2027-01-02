package io.github.lengsukq.opaldesk

import android.content.Context
import android.os.IBinder
import io.github.lengsukq.opaldesk.external.WiredWindowModeVote
import io.github.lengsukq.opaldesk.external.ModeRequestTargets
import io.github.lengsukq.opaldesk.external.OutputModeTarget
import io.github.lengsukq.opaldesk.external.SlotModeVersion
import io.github.lengsukq.opaldesk.input.DisplayModeOutcome
import java.util.concurrent.Executors
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.external.ResolutionOutputChannel
import io.github.lengsukq.opaldesk.external.SlotResolutionAction
import io.github.lengsukq.opaldesk.external.SlotResolutionEvalInput
import io.github.lengsukq.opaldesk.external.SlotResolutionPolicy
import io.github.lengsukq.opaldesk.prefs.CastAndCompanionPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.WorkspaceProfileConfig
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.protocol.HostBlackoutMode
import kotlin.math.roundToInt

// Keep manual and slot replay transactions in submission order without blocking the UI or other Binder work.
private val displayModeRequests = Executors.newSingleThreadExecutor { task ->
    Thread(task, "OpalDisplayMode").apply { isDaemon = true }
}

internal fun BridgeClient.setExternalDisplayModeDetailed(
    displayId: Int,
    width: Int,
    height: Int,
    fps: Float,
    scalingMode: Int,
    previewTicket: Long = 0,
    physicalOnly: Boolean = false,
    automaticSlotReplay: SlotModeVersion? = null,
    onDone: ((Int) -> Unit)?,
) {
    mainHandler.post {
        val slotVersion = SlotModeVersion.from(ProfileConfigStore.stateFlow.value)
        if (automaticSlotReplay != null && automaticSlotReplay != slotVersion) return@post
        val requested = OutputModeTarget(width, height, fps, scalingMode)
        val target = ModeRequestTargets.capture(appContext, mainHandler, displayId, slotVersion,
            requested, automatic = automaticSlotReplay != null)
        if (target == null) {
            if (automaticSlotReplay == null) onDone?.invoke(DisplayModeOutcome.UNCONFIRMED)
            return@post
        }
        if (automaticSlotReplay != null) {
            OpalLogStore.i("Slots", "Applying Slot ${automaticSlotReplay.slotId + 1} resolution " +
                "${width}x${height}@${fps}Hz (scaling=$scalingMode) [connection_replay]")
        }
        // Capture endpoint before queueing a potentially delayed request; fail closed on a legacy daemon.
        ioExec.execute {
            val svc = getService()
            val key = if (svc != null && displayId > 0 && ModeRequestTargets.current(target)) {
                transact(svc, BridgeProtocol.Tx.EXTERNAL_MODE_GUARD, false, { d ->
                    d.writeInt(displayId); d.writeInt(DisplayModeOutcome.QUERY_CONNECTION)
                }) { it.readString() }
            } else null
            mainHandler.post deliver@{
                if (svc == null || !ModeRequestTargets.current(target) || (displayId > 0 && key.isNullOrEmpty()) ||
                    (automaticSlotReplay != null && automaticSlotReplay != SlotModeVersion.from(ProfileConfigStore.stateFlow.value))) {
                    ModeRequestTargets.complete(target, DisplayModeOutcome.UNCONFIRMED)
                    ModeRequestTargets.release(target)
                    onDone?.invoke(DisplayModeOutcome.UNCONFIRMED)
                    return@deliver
                }
                val vote = WiredWindowModeVote.begin(displayId, width, height, fps, scalingMode)
                submitExternalModeRequest(svc, target, key, width, height, fps, scalingMode, previewTicket,
                    physicalOnly, automaticSlotReplay) { result ->
                    WiredWindowModeVote.finish(vote, result)
                    onDone?.invoke(result)
                }
            }
        }
    }
}

internal fun BridgeClient.finishExternalModePreview(id: Int, ticket: Long, keep: Boolean, onDone: (Boolean) -> Unit) {
    displayModeRequests.execute {
        val svc = getService()
        val ok = svc != null && transact(svc, BridgeProtocol.Tx.EXTERNAL_MODE_GUARD, false, { d ->
            d.writeInt(id)
            d.writeInt(if (keep) DisplayModeOutcome.KEEP_PREVIEW else DisplayModeOutcome.REVERT_PREVIEW)
            d.writeLong(ticket)
        }) { it.readInt() != 0 } == true
        BridgeService.requestExternalDisplayRescan(0)
        mainHandler.post { onDone(ok) }
    }
}

private fun BridgeClient.submitExternalModeRequest(svc: IBinder?, target: ModeRequestTargets.Target, key: String?,
    width: Int, height: Int, fps: Float, scalingMode: Int, previewTicket: Long, physicalOnly: Boolean,
    automaticSlotReplay: SlotModeVersion?, onDone: (Int) -> Unit,
) {
    displayModeRequests.execute {
        val displayId = target.id
        val outcome = if (svc != null && ModeRequestTargets.current(target) && (displayId == -1 || !key.isNullOrEmpty()) &&
            (automaticSlotReplay == null || automaticSlotReplay == SlotModeVersion.from(ProfileConfigStore.stateFlow.value))) {
            transact(
                svc,
                BridgeProtocol.Tx.SET_EXTERNAL_DISPLAY_MODE,
                oneway = false,
                writeArgs = { d ->
                    d.writeInt(displayId)
                    d.writeInt(width)
                    d.writeInt(height)
                    d.writeInt((fps * 100f).toInt())
                    d.writeInt(scalingMode)
                    d.writeString(key)
                    d.writeLong(previewTicket)
                    d.writeInt(if (physicalOnly) 1 else 0)
                },
            ) { reply ->
                val accepted = reply.readInt() != 0
                if (reply.dataAvail() >= Int.SIZE_BYTES) reply.readInt()
                else if (accepted) DisplayModeOutcome.SETTINGS_APPLIED else DisplayModeOutcome.REJECTED
            } ?: DisplayModeOutcome.REJECTED
        } else {
            DisplayModeOutcome.REJECTED
        }
        if (DisplayModeOutcome.applied(outcome) && ModeRequestTargets.current(target)) {
            if (displayId < 0) {
                val activeRemoteId = _remoteStatusFlow.value.desktopDisplayId
                remoteCustomResolutionOverriddenDisplayId =
                    if ((width > 0 || height > 0 || fps > 0f) && activeRemoteId > 0) activeRemoteId else -1
            } else if (displayId > 0) {
                externalNative1To1ActiveDisplayId =
                    if (scalingMode == BridgeProtocol.ExternalScaling.NATIVE_1TO1) displayId else -1
            }
            refreshRemoteStatus()
            refreshStatus()
            BridgeService.requestExternalDisplayRescan(0L)
            BridgeService.requestExternalDisplayRescan(350L)
        }
        if (outcome == DisplayModeOutcome.UNCONFIRMED) BridgeService.requestExternalDisplayRescan(0L)
        mainHandler.post {
            val latest = ModeRequestTargets.current(target)
            ModeRequestTargets.complete(target, outcome)
            ModeRequestTargets.release(target)
            onDone(if (latest) outcome else DisplayModeOutcome.UNCONFIRMED)
        }
    }
}

internal fun BridgeClient.syncSlotDisplayPrefsSync(svc: IBinder, profile: WorkspaceProfileConfig) {
    val prefs = profile.displayPreferences
    transact(svc, BridgeProtocol.Tx.UPDATE_DISPLAY_PREFS, oneway = false, writeArgs = { d ->
        d.writeInt(profile.targetFps)
        d.writeInt(profile.windowDpiScalePct)
        prefs.windowSupersampleMode?.let { d.writeInt(it) }
    }) { it.readInt() }
    syncSlotCastPrefsSync(svc, profile)
}

internal fun BridgeClient.syncSlotCastPrefsSync(svc: IBinder, profile: WorkspaceProfileConfig) {
    val prefs = profile.displayPreferences
    sendCastAudioDestination(svc, prefs.castAudioOnPhone)
    transact(svc, BridgeProtocol.Tx.SET_CAST_AUDIO_BITRATE, oneway = false, writeArgs = { d -> d.writeInt(prefs.audioBitrate) }) { it.readInt() }
    transact(svc, BridgeProtocol.Tx.SET_PSEUDO_BLACKOUT_MODE, oneway = false, writeArgs = { d -> d.writeInt(if (prefs.pseudoBlackout) 1 else 0) }) { it.readInt() }
}

internal fun BridgeClient.updateMouseTouchCompatibilityAsyncImpl(enabled: Boolean) {
    ioExec.execute {
        val svc = getService() ?: return@execute
        transact(svc, BridgeProtocol.Tx.UPDATE_DISPLAY_PREFS, oneway = false, writeArgs = { d ->
            repeat(5) { d.writeInt(-1) }
            d.writeInt(if (enabled) 1 else 0)
        }) { it.readInt() }
        refreshStatus()
    }
}

internal fun BridgeClient.setKeepCastUnlockedAsyncImpl(enabled: Boolean) {
    ioExec.execute {
        val svc = getService() ?: return@execute
        val accepted = transact(
            svc,
            BridgeProtocol.Tx.SET_KEEP_CAST_UNLOCKED,
            oneway = false,
            writeArgs = { d -> d.writeInt(if (enabled) 1 else 0) },
        ) { it.readInt() != 0 } ?: false
        if (!accepted) OpalLogStore.w("Cast", "keep_cast_unlocked_sync_rejected enabled=$enabled")
    }
}

internal fun BridgeClient.updateFollowAppOrientationAsyncImpl(enabled: Boolean) {
    ioExec.execute {
        val svc = getService() ?: return@execute
        transact(svc, BridgeProtocol.Tx.UPDATE_DISPLAY_PREFS, oneway = false, writeArgs = { d ->
            repeat(4) { d.writeInt(-1) }
            d.writeInt(if (enabled) 1 else 0)
        }) { it.readInt() }
        refreshStatus()
    }
}

internal fun BridgeClient.updateDefaultWindowPresetAsyncImpl(preset: Int) {
    if (preset !in BridgeProtocol.WindowPreset.PORTRAIT..BridgeProtocol.WindowPreset.DESKTOP) return
    ioExec.execute {
        val svc = getService() ?: return@execute
        transact(svc, BridgeProtocol.Tx.UPDATE_DISPLAY_PREFS, oneway = false, writeArgs = { d ->
            d.writeInt(-1) // Leave FPS unchanged.
            d.writeInt(-1) // Leave DPI unchanged.
            d.writeInt(-1) // Leave supersampling unchanged.
            d.writeInt(preset)
        }) { it.readInt() }
        refreshStatus()
    }
}

internal fun hostScreenStateLabel(status: DaemonStatus): Int = when (status.hostBlackoutMode) {
    HostBlackoutMode.PHYSICAL_REQUESTED -> R.string.tile_host_screen_off_sub
    HostBlackoutMode.OVERLAY_PREFERRED -> R.string.host_screen_overlay_active
    HostBlackoutMode.UNKNOWN -> R.string.host_screen_state_unknown
}

internal fun hostPowerMessage(screenOn: Boolean, accepted: Boolean?, status: DaemonStatus?): Int = when {
    accepted == false && screenOn -> R.string.toast_host_screen_wake_failed
    accepted == false -> R.string.toast_host_screen_overlay_failed
    accepted == null || status?.connected != true || status.restartRequired || status.hostScreenOff == screenOn ->
        R.string.toast_host_screen_unconfirmed
    screenOn -> R.string.toast_host_screen_on
    status.hostBlackoutMode == HostBlackoutMode.OVERLAY_PREFERRED -> R.string.toast_host_screen_overlay
    else -> R.string.toast_host_screen_unconfirmed
}

internal fun canSubmitPhysicalOff(hasBinder: Boolean, status: DaemonStatus): Boolean =
    hasBinder && status.engineReady && status.protocolVersion == BridgeProtocol.PROTOCOL_VERSION

private fun BridgeClient.submitPhysicalOff(
    svc: IBinder?, onSubmitted: ((Boolean) -> Unit)?, onFeedback: ((Int) -> Unit)?,
) {
    val submit = canSubmitPhysicalOff(svc != null, _statusFlow.value)
    if (onSubmitted != null || onFeedback != null) mainHandler.post {
        onSubmitted?.invoke(submit)
        onFeedback?.invoke(if (submit) R.string.toast_host_screen_off_hint else R.string.toast_host_screen_unconfirmed)
    }
    if (svc == null || !submit) return

    OpalLogStore.i("ScreenPower", "dispatch physical-off")
    // Preserve ordering with wake/exit on desktopControlExec. No power result is
    // returned to the app or compared with a status poll; the daemon pushes state independently.
    transact(svc, BridgeProtocol.Tx.REQUEST_HOST_PHYSICAL_OFF, oneway = false, writeArgs = {}) { Unit }
}

internal fun BridgeClient.requestHostPowerFeedback(
    screenOn: Boolean, source: HostScreenPowerSource = HostScreenPowerSource.MANUAL, onFeedback: (Int) -> Unit,
) = setHostScreenPowerAsyncImpl(screenOn, null, onFeedback, source = source)

internal fun BridgeClient.restoreHostScreenAsync(source: HostScreenPowerSource) =
    setHostScreenPowerAsyncImpl(screenOn = true, onDone = null, automaticRestore = true, source = source)

/** The broadcast is a hint only; an old daemon must never fall back to an active wake request. */
internal fun BridgeClient.reconcileHostScreenBroadcastAsync(userPresent: Boolean) {
    val receivedUptime = android.os.SystemClock.uptimeMillis()
    val daemon = currentBinderFast() ?: return
    desktopControlExec.execute {
        val status = _statusFlow.value
        if (!canReconcileHostScreenBroadcast(currentBinderFast() === daemon, status)) return@execute
        OpalLogStore.i("ScreenPower", "broadcast hint=${if (userPresent) "user_present" else "screen_on"}" +
            " receivedUptime=$receivedUptime mode=${status.hostBlackoutMode} rootEnhanced=${status.rootEnhanced}")
        transact(daemon, BridgeProtocol.Tx.RECONCILE_HOST_SCREEN_BROADCAST, oneway = false, writeArgs = {
            it.writeLong(receivedUptime)
            it.writeInt(if (userPresent) 1 else 0)
        }) { it.readInt() != 0 }
        // No explicit wake fallback: the daemon reports changes via its normal status listener.
    }
}

internal fun canReconcileHostScreenBroadcast(sameDaemon: Boolean, status: DaemonStatus): Boolean =
    sameDaemon && status.connected && !status.restartRequired && status.hostScreenOff &&
        status.protocolVersion == BridgeProtocol.PROTOCOL_VERSION

// A blackout may still be queued at disposal. Only skip a restore when we have actually
// observed the transition from off to on, never on stale/unknown state or explicit input.
internal fun redundantHostRestore(automatic: Boolean, wasOff: Boolean, now: DaemonStatus): Boolean =
    automatic && wasOff && now.connected && !now.restartRequired && !now.hostScreenOff

internal fun BridgeClient.setHostScreenPowerAsyncImpl(
    screenOn: Boolean, onDone: ((Boolean) -> Unit)?, onFeedback: ((Int) -> Unit)? = null,
    automaticRestore: Boolean = false,
    source: HostScreenPowerSource, wakeKey: String? = null, keyRepeat: Boolean? = null,
) {
    val requestedBinder = currentBinderFast()
    val originGrant = DesktopSessionCoordinator.commandGrant()
    val wasOff = _statusFlow.value.hostScreenOff
    desktopControlExec.execute {
        // Wake is a Display 0 recovery operation, not owned by a renderer lease.
        // Keep daemon identity checks; only blackout requests require the originating session.
        val svc = requestedBinder?.takeIf { currentBinderFast() === it &&
            (screenOn || DesktopSessionCoordinator.isControlOriginCurrent(originGrant)) }
        if (screenOn && svc != null && redundantHostRestore(automaticRestore, wasOff, _statusFlow.value)) {
            OpalLogStore.i("ScreenPower", "restore already_on source=$source")
            return@execute
        }
        val start = android.os.SystemClock.elapsedRealtime()
        val output = io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge.sessionFlow.value
        OpalLogStore.i("ScreenPower", "request on=$screenOn source=$source wakeKey=$wakeKey keyRepeat=$keyRepeat daemon=${svc != null}" +
            " previouslyOff=${_statusFlow.value.hostScreenOff} mode=${_statusFlow.value.hostBlackoutMode} cast=${_remoteStatusFlow.value.connected}" +
            " output=${output.mode} display=${output.displayId} systemWireless=${output.isWirelessDisplay} remoteDisplay=${output.isRemoteCastDisplay}" +
            " uid=${_statusFlow.value.daemonUid} rootEnhanced=${_statusFlow.value.rootEnhanced}" +
            " lastActivationAttempt=${AdbBootstrap.lastActivationAttemptLabel()} uptimeMs=${android.os.SystemClock.uptimeMillis()}")
        if (!screenOn && !ProfileConfigStore.workingConfig.displayPreferences.pseudoBlackout) {
            submitPhysicalOff(svc, onDone, onFeedback)
            return@execute
        }
        // Do not use a stale slot mode when syncing the user's explicit overlay choice. Wake is independent.
        val modeReady = screenOn || (svc != null &&
            transact(svc, BridgeProtocol.Tx.SET_PSEUDO_BLACKOUT_MODE, oneway = false, writeArgs = { d ->
                d.writeInt(1)
            }) { it.readInt() } == 1)
        val accepted = if (svc != null && modeReady) {
            transact(
                svc,
                BridgeProtocol.Tx.SET_HOST_SCREEN_POWER,
                oneway = false,
                writeArgs = { d -> d.writeInt(if (screenOn) 1 else 0) },
            ) { it.readInt() != 0 }
        } else null
        val ok = accepted == true
        val status = refreshStatus().takeIf { svc != null && currentBinderFast() === svc }
        val message = hostPowerMessage(screenOn, accepted, status)
        val result = "result on=$screenOn pseudo=${!screenOn} modeReady=$modeReady accepted=$accepted reportedOff=${status?.hostScreenOff}" +
            " mode=${status?.hostBlackoutMode} uid=${status?.daemonUid} rootEnhanced=${status?.rootEnhanced}" +
            " lastActivationAttempt=${AdbBootstrap.lastActivationAttemptLabel()} elapsedMs=${android.os.SystemClock.elapsedRealtime() - start}"
        if (ok && message != R.string.toast_host_screen_unconfirmed) OpalLogStore.i("ScreenPower", result)
        else OpalLogStore.w("ScreenPower", result)
        if (onDone != null || onFeedback != null) mainHandler.post {
            onDone?.invoke(ok)
            onFeedback?.invoke(message)
        }
    }
}

internal fun BridgeClient.tryWakeHostScreenFromKeyEventImpl(event: android.view.KeyEvent): Boolean {
    if (!_statusFlow.value.hostScreenOff) return false
    val isWakeKey = when (event.keyCode) {
        android.view.KeyEvent.KEYCODE_VOLUME_UP,
        android.view.KeyEvent.KEYCODE_VOLUME_DOWN,
        android.view.KeyEvent.KEYCODE_POWER,
        android.view.KeyEvent.KEYCODE_WAKEUP -> true
        else -> false
    }
    if (!isWakeKey) return false
    if (event.action == android.view.KeyEvent.ACTION_DOWN) {
        val source = runCatching {
            val device = event.device
            HostScreenPowerSource.keyDevice(device != null, device?.isExternal == true, device?.isVirtual == true)
        }.getOrDefault(HostScreenPowerSource.KEY_UNKNOWN)
        setHostScreenPowerAsyncImpl(true, null, source = source,
            wakeKey = android.view.KeyEvent.keyCodeToString(event.keyCode), keyRepeat = event.repeatCount > 0)
    }
    return true
}

internal fun BridgeClient.updateDisplayPrefsAsyncImpl(
    targetFps: Int,
    windowDpiScalePct: Int,
    windowSupersampleMode: Int,
) {
    ProfileConfigStore.persistWorkingDisplayPrefs(
        ctx = appContext,
        targetFps = targetFps,
        windowDpiScalePct = windowDpiScalePct,
        windowSupersampleMode = windowSupersampleMode,
    )
    desktopControlExec.execute {
        val svc = getService() ?: return@execute
        syncSlotDisplayPrefsSync(svc, ProfileConfigStore.workingConfig)
        refreshStatus()
        refreshSceneSnapshot()
    }
}

internal fun BridgeClient.launchExternalDesktopOnDisplayAsyncImpl(
    displayId: Int,
    isWireless: Boolean,
    reservation: PhysicalLaunchGrant,
    launchToken: Long,
    onDone: ((Boolean) -> Unit)?,
) {
    if (displayId <= 0) {
        if (onDone != null) mainHandler.post { onDone(false) }
        return
    }
    ioExec.execute {
        val svc = reservation.daemon.takeIf { currentBinderFast() === it }
        val ok = if (svc != null) {
            transact(
                svc,
                BridgeProtocol.Tx.LAUNCH_EXTERNAL_DESKTOP,
                oneway = false,
                writeArgs = { d ->
                    d.writeInt(displayId)
                    d.writeInt(if (isWireless) 1 else 0)
                    d.writeLong(reservation.generation)
                    d.writeLong(launchToken)
                },
            ) { it.readInt() != 0 } ?: false
        } else {
            false
        }
        if (onDone != null) mainHandler.post { onDone(ok) }
    }
}

internal fun BridgeClient.enableConnectedExternalDisplaysAsyncImpl(onDone: (Int) -> Unit) {
    ioExec.execute {
        val svc = getService()
        val count = if (svc != null) transact(svc, BridgeProtocol.Tx.ENABLE_CONNECTED_EXTERNAL_DISPLAYS,
            oneway = false, writeArgs = {}) { it.readInt() } ?: 0 else 0
        mainHandler.post { onDone(count) }
    }
}

internal fun BridgeClient.setGlobalCustomDpiAsyncImpl(ctx: Context?, globalCustomDpi: Int) {
    bindAppContext(ctx)
    val updated = ProfileConfigStore.setWorkingGlobalCustomDpi(globalCustomDpi)
    val gen = globalDpiGen.incrementAndGet()
    dpiExec.execute {
        val current = ProfileConfigStore.workingConfig
        if (globalDpiGen.get() != gen || current.id != updated.id ||
            current.globalCustomDpi != updated.globalCustomDpi) return@execute
        val svc = getService() ?: return@execute
        transact(
            svc,
            BridgeProtocol.Tx.SET_ADVANCED_DPI_CONFIG,
            oneway = false,
            writeArgs = { d ->
                d.writeInt(updated.globalCustomDpi)
                d.writeInt(0)
                d.writeString("")
            },
        ) { it.readInt() }
        if (globalDpiGen.get() == gen) {
            refreshStatus()
            refreshSceneSnapshot()
        }
    }
}

internal fun BridgeClient.setAppCustomDpiAsyncImpl(ctx: Context?, pkg: String, customDpi: Int) {
    bindAppContext(ctx)
    val clamped = ProfileConfigStore.normalizeAppDisplayPreference(customDpi)
    val updated = ProfileConfigStore.persistWorkingAppDisplayPreference(ctx, pkg, clamped)
    // App edits must not cancel a queued global DPI update. Coalesce only within this package.
    val gen = appDpiGenByPkg.merge(pkg, 1L, Long::plus)
    dpiExec.execute {
        val current = ProfileConfigStore.workingConfig
        if (appDpiGenByPkg[pkg] != gen || current.id != updated.id ||
            (current.appCustomDpis[pkg] ?: 0) != clamped) return@execute
        val svc = getService() ?: return@execute
        transact(
            svc,
            BridgeProtocol.Tx.SET_APP_CUSTOM_DPI,
            oneway = false,
            writeArgs = { d ->
                d.writeString(pkg)
                d.writeInt(clamped)
            },
        ) { it.readInt() }
        if (appDpiGenByPkg[pkg] == gen) {
            refreshSceneSnapshot()
        }
    }
}

internal fun BridgeClient.syncProfileToDaemonAsyncImpl(
    profile: WorkspaceProfileConfig,
    onDone: (() -> Unit)?,
) {
    val revision = ProfileConfigStore.stateFlow.value.loadRevision
    desktopControlExec.execute {
        val current = ProfileConfigStore.stateFlow.value
        if (current.loadRevision != revision || current.activeSlotId != profile.id) return@execute
        val svc = getService()
        if (svc != null) {
            syncProfileToDaemonSync(svc, current.workingConfig)
            refreshStatus()
            refreshSceneSnapshot()
        }
        if (onDone != null) mainHandler.post(onDone)
    }
}

internal fun BridgeClient.dispatchSlotResolutionAction(
    targetDisplayId: Int,
    action: SlotResolutionAction,
    slotId: Int,
    reason: String,
) {
    val mode = when (action) {
        is SlotResolutionAction.ApplyCustom -> OutputModeTarget(action.spec.width, action.spec.height,
            action.spec.fps.toFloat(), action.scalingMode)
        is SlotResolutionAction.ApplyNative1To1 -> OutputModeTarget(action.nativeWidth, action.nativeHeight,
            0f, BridgeProtocol.ExternalScaling.NATIVE_1TO1)
        is SlotResolutionAction.AutoNormalizeNative -> OutputModeTarget(action.nativeWidth, action.nativeHeight,
            0f, BridgeProtocol.ExternalScaling.SMART_AUTO)
        is SlotResolutionAction.RestoreNative -> OutputModeTarget(0, 0, 0f, action.scalingMode)
        SlotResolutionAction.NoOp -> return
    }
    val currentSlot = SlotModeVersion.from(ProfileConfigStore.stateFlow.value)
    if (currentSlot.slotId != slotId) return
    val automatic = targetDisplayId > 0 && !reason.startsWith("manual_")
    setExternalDisplayModeDetailed(
        displayId = targetDisplayId, width = mode.width, height = mode.height, fps = mode.fps,
        scalingMode = mode.scalingMode, automaticSlotReplay = currentSlot.takeIf { automatic },
    ) { outcome ->
        // Only a completed/admitted request has a corresponding result; no retries on failure.
        OpalLogStore.i("Slots", "Slot ${slotId + 1} resolution ${mode.width}x${mode.height}@${mode.fps}Hz " +
            "(scaling=${mode.scalingMode}) [$reason] outcome=$outcome")
    }
}

internal fun BridgeClient.applySlotResolutionForCurrentOutputImpl(
    slot: WorkspaceProfileConfig,
    ext: BridgeService.ExternalDisplayInfo?,
    remote: io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus,
    previousNative1To1Active: Boolean,
    restoreNativeIfUnset: Boolean,
    reason: String,
) {
    if (!_statusFlow.value.connected) return
    // GameStream negotiates its own resolution before PLAY. Never apply a
    // local/OpalCast slot to the active Moonlight output.
    if (remote.moonlightActive) return
    when {
        ext != null -> {
            val action = SlotResolutionPolicy.evaluate(
                SlotResolutionEvalInput(
                    channel = ResolutionOutputChannel.EXTERNAL_DISPLAY,
                    slot = slot,
                    currentWidth = ext.width,
                    currentHeight = ext.height,
                    currentFps = ext.refreshRateHz,
                    nativeWidth = ext.nativeWidth,
                    nativeHeight = ext.nativeHeight,
                    isCustomSizeOverride = ext.isCustomSizeOverride,
                    previousNative1To1Active = previousNative1To1Active ||
                        externalNative1To1ActiveDisplayId == ext.displayId,
                    hasAnisotropyDistortion = ext.hasAnisotropyDistortion,
                    mirrorCollapsed = ext.logicalMirrorCollapsed,
                    restoreNativeIfUnset = restoreNativeIfUnset,
                ),
            )
            dispatchSlotResolutionAction(
                targetDisplayId = ext.displayId,
                action = action,
                slotId = slot.id,
                reason = "${reason}_ext",
            )
        }
        remote.hasActiveDesktopCast -> {
            val curHz = (remote.fpsX100 / 100f).roundToInt().coerceAtLeast(24)
            val isOverridden = remoteCustomResolutionOverriddenDisplayId > 0 &&
                remoteCustomResolutionOverriddenDisplayId == remote.desktopDisplayId
            val action = SlotResolutionPolicy.evaluate(
                SlotResolutionEvalInput(
                    channel = ResolutionOutputChannel.REMOTE_CAST,
                    slot = slot,
                    currentWidth = remote.width,
                    currentHeight = remote.height,
                    currentFps = curHz,
                    isCustomSizeOverride = isOverridden,
                    restoreNativeIfUnset = restoreNativeIfUnset,
                ),
            )
            dispatchSlotResolutionAction(
                targetDisplayId = -1,
                action = action,
                slotId = slot.id,
                reason = "${reason}_cast",
            )
        }
    }
}

internal fun BridgeClient.switchProfileSlotAndApplyDisplayAsyncImpl(
    ctx: Context?,
    slotId: Int,
    onDone: ((WorkspaceProfileConfig) -> Unit)?,
) {
    bindAppContext(ctx)
    val previousSlot = ProfileConfigStore.workingConfig
    val loaded = ProfileConfigStore.loadSlot(ctx, slotId)
    val ext = BridgeService.externalDisplayFlow.value
    val remote = _remoteStatusFlow.value

    applySlotResolutionForCurrentOutputImpl(
        slot = loaded,
        ext = ext,
        remote = remote,
        previousNative1To1Active = previousSlot.externalNative1To1,
        restoreNativeIfUnset = true,
        reason = "manual_switch",
    )

    syncProfileToDaemonAsyncImpl(loaded) {
        onDone?.invoke(loaded)
    }
}

internal fun BridgeClient.syncProfileToDaemonSync(
    svc: IBinder,
    profile: WorkspaceProfileConfig,
    reconnect: Boolean = false,
) {
    val inputAck = transact(
        svc,
        BridgeProtocol.Tx.UPDATE_COMPOSITOR_CONFIG,
        oneway = false,
        writeArgs = { d ->
            d.writeInt(profile.inputBackendMode)
            d.writeInt(profile.maxVdCount)
            d.writeInt(-1)
            d.writeInt(-1)
            d.writeInt(-1)
        },
    ) { it.readInputConfigAck() }
    logInputModeRequest(if (reconnect) "reconnect" else "slot", profile.id, profile.inputBackendMode, inputAck)
    syncSlotDisplayPrefsSync(svc, profile)
    transact(
        svc,
        BridgeProtocol.Tx.SET_KEEP_CAST_UNLOCKED,
        oneway = false,
        writeArgs = { d ->
            d.writeInt(if (CastAndCompanionPrefs.isKeepCastUnlocked(appContext)) 1 else 0)
        },
    ) { it.readInt() }
    // Reconnection must not replace the daemon's newer persisted window memory
    // with the last explicitly saved slot. Explicit slot switches still apply
    // their saved bounds, without dropping entries absent from the slot.
    if (reconnect) {
        val json = transact(svc, BridgeProtocol.Tx.GET_ADVANCED_CONFIG_STATE, oneway = false, writeArgs = {}) {
            it.readString().orEmpty()
        }
        ProfileConfigStore.mergeDaemonBoundsIntoWorking(json)
    } else {
        transact(
            svc,
            BridgeProtocol.Tx.SYNC_APP_WINDOW_BOUNDS,
            oneway = false,
            writeArgs = { d -> d.writeString(profile.formatAppBoundsForDaemon()) },
        ) { it.readInt() }
    }
    transact(
        svc,
        BridgeProtocol.Tx.SET_ADVANCED_DPI_CONFIG,
        oneway = false,
        writeArgs = { d ->
            d.writeInt(profile.globalCustomDpi)
            d.writeInt(1)
            d.writeString(profile.formatAppDpisForDaemon())
        },
    ) { it.readInt() }
}

internal fun BridgeClient.pullDaemonWindowBoundsSyncImpl() {
    val svc = getService() ?: return
    val json = transact(svc, BridgeProtocol.Tx.GET_ADVANCED_CONFIG_STATE, oneway = false, writeArgs = {}) {
        it.readString().orEmpty()
    }
    ProfileConfigStore.mergeDaemonBoundsIntoWorking(json)
}

internal fun BridgeClient.pullDaemonWindowBoundsAsyncImpl(onDone: (() -> Unit)?) {
    ioExec.execute {
        pullDaemonWindowBoundsSync()
        if (onDone != null) mainHandler.post(onDone)
    }
}
