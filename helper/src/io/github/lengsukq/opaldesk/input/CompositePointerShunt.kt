package io.github.lengsukq.opaldesk.input

import android.view.KeyEvent
import android.view.MotionEvent
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.external.ExternalInputRescue
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol

/**
 * Helper half of the composite mouse split. The daemon only arms it while the user-selected
 * physical wired target is active; daemon-side policy remains the final authority.
 */
internal object CompositePointerShunt {
    private const val EVENT_MOTION = 1
    private const val EVENT_KEY = 2
    private val replayGuard = CompositePointerReplayGuard()
    private var desiredDisplayId = -1
    private var reportedDisplayId = -1

    @Synchronized
    fun syncForTarget(targetMode: Int, externalDisplayId: Int) {
        val desired = targetMode == AppPrefs.MOUSE_TARGET_EXTERNAL && isEligible(externalDisplayId)
        desiredDisplayId = if (desired) externalDisplayId else -1
        publishDesired()
    }

    fun refreshFromCurrentState() {
        val session = ExternalTrackpadBridge.sessionFlow.value
        syncForTarget(AppPrefs.mouseTargetFlow.value, session.displayId)
    }

    @Synchronized
    fun restoreAfterReconnect() = publishDesired()

    fun withdraw() = syncForTarget(-1, -1)

    fun interceptMotion(event: MotionEvent, hostDisplayId: Int): Boolean {
        if (!CompositePointerDispatchPolicy.isPureGamepadMotion(
                event.actionMasked, event.source, event.pointerCount, event.getToolType(0), event.buttonState,
                event.getAxisValue(MotionEvent.AXIS_RELATIVE_X), event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y),
            )
        ) return false
        val now = System.nanoTime()
        val key = motionKey(event)
        if (replayGuard.consumeIfReplay(key, now)) return false
        if (!shouldIntercept(hostDisplayId)) return false
        val svc = BridgeClient.currentBinderFast() ?: return false
        replayGuard.record(key, now)
        sendCopy(MotionEvent.obtain(event), EVENT_MOTION, hostDisplayId, svc)
        return true
    }

    fun interceptKey(event: KeyEvent, hostDisplayId: Int): Boolean {
        if (!CompositePointerDispatchPolicy.isPureGamepadKey(
                event.action, event.source, CompositePointerDispatchPolicy.isGamepadKeyCode(event.keyCode),
            )
        ) return false
        val now = System.nanoTime()
        val key = keyKey(event)
        if (replayGuard.consumeIfReplay(key, now)) return false
        if (!shouldIntercept(hostDisplayId)) return false
        val svc = BridgeClient.currentBinderFast() ?: return false
        replayGuard.record(key, now)
        sendCopy(KeyEvent(event), EVENT_KEY, hostDisplayId, svc)
        return true
    }

    private fun shouldIntercept(displayId: Int): Boolean {
        synchronized(this) {
            if (displayId <= 0 || desiredDisplayId != displayId || reportedDisplayId != displayId) return false
        }
        if (BridgeClient.currentBinderFast() == null) return false
        val status = BridgeClient.statusFlow.value
        if (!status.connected || status.restartRequired
            || status.protocolVersion != BridgeProtocol.PROTOCOL_VERSION
        ) return false
        val session = ExternalTrackpadBridge.sessionFlow.value
        return session.displayId == displayId && isEligible(displayId)
    }

    private fun isEligible(displayId: Int): Boolean {
        if (displayId <= 0 || BridgeClient.localDesktopMousePinned) return false
        val session = ExternalTrackpadBridge.sessionFlow.value
        if (!session.isPhysicalActive || session.displayId != displayId
            || session.isRemoteCastDisplay || session.isWirelessDisplay
        ) return false
        if (ExternalInputRescue.session.value != null) return false
        val beta = BetaPeripheralLockClient.state.value
        if (beta.enabled || beta.global) return false
        val remote = BridgeClient.remoteStatusFlow.value
        if (remote.blocksPeerReceiving || remote.hasActiveProjectionDesktop || remote.hasActiveDesktopCast) return false
        return true
    }

    @Synchronized
    private fun publishDesired() {
        val svc = BridgeClient.currentBinderFast()
        if (svc == null) {
            reportedDisplayId = -1
            return
        }
        if (!BridgeClient.statusFlow.value.connected) BridgeClient.refreshStatus()
        if (BridgeClient.currentBinderFast() !== svc) {
            reportedDisplayId = -1
            return
        }
        val desired = desiredDisplayId
        if (desired > 0) {
            val accepted = BridgeClient.transact(
                svc, BridgeProtocol.Tx.SET_COMPOSITE_POINTER_SHUNT, oneway = false,
                writeArgs = {
                    it.writeInt(desired)
                    it.writeInt(1)
                },
            ) { it.readInt() == 1 }
            reportedDisplayId = if (accepted == true && desiredDisplayId == desired) desired else -1
            return
        }
        val previous = reportedDisplayId
        reportedDisplayId = -1
        if (previous > 0) {
            BridgeClient.transact(svc, BridgeProtocol.Tx.SET_COMPOSITE_POINTER_SHUNT, oneway = false,
                writeArgs = {
                    it.writeInt(previous)
                    it.writeInt(0)
                }) { it.readInt() }
        }
    }

    private fun sendCopy(event: android.view.InputEvent, kind: Int, displayId: Int, svc: android.os.IBinder) {
        BridgeClient.inputExec.execute {
            try {
                BridgeClient.transact(svc, BridgeProtocol.Tx.INJECT_COMPOSITE_POINTER_EVENT, oneway = true,
                    writeArgs = {
                        it.writeInt(displayId)
                        it.writeInt(kind)
                        event.writeToParcel(it, 0)
                    }, readReply = { Unit })
            } finally {
                if (event is MotionEvent) event.recycle()
            }
        }
    }

    private fun motionKey(event: MotionEvent): CompositePointerReplayKey {
        var axes = 17L
        for (axis in 0..63) axes = 31L * axes + java.lang.Float.floatToIntBits(event.getAxisValue(axis))
        return CompositePointerReplayKey(
            kind = EVENT_MOTION, action = event.actionMasked, source = event.source,
            deviceId = event.deviceId, eventTime = event.eventTime, downTime = event.downTime,
            metaState = event.metaState, keyCode = 0, repeatCount = 0, scanCode = 0,
            x = event.x, y = event.y, buttonState = event.buttonState,
            actionButton = event.actionButton, pointerCount = event.pointerCount,
            toolType = event.getToolType(0), axisHash = axes,
        )
    }

    private fun keyKey(event: KeyEvent) = CompositePointerReplayKey(
        kind = EVENT_KEY, action = event.action, source = event.source, deviceId = event.deviceId,
        eventTime = event.eventTime, downTime = event.downTime, metaState = event.metaState,
        keyCode = event.keyCode, repeatCount = event.repeatCount, scanCode = event.scanCode,
        x = 0f, y = 0f, buttonState = 0, actionButton = 0, pointerCount = 0, toolType = 0, axisHash = 0L,
    )
}
