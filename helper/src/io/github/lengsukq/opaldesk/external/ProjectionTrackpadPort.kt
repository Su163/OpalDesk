package io.github.lengsukq.opaldesk.external

import android.os.IBinder
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus

/** Holds the authenticated daemon and desktop lease that owned the UI when it opened. */
internal class ProjectionTrackpadPort private constructor(
    private val binder: IBinder,
    private val displayId: Int,
    private val lease: Long,
) {
    private val gesture = SystemClock.elapsedRealtimeNanos().coerceAtLeast(1)
    private val queue = AirMouseWindowQueue { BridgeClient.inputExec.execute(it) }

    fun matches(remote: RemoteStreamStatus): Boolean =
        BridgeClient.isCurrentBinderFast(binder) && remote.hasActiveProjectionDesktop &&
            remote.desktopDisplayId == displayId && remote.projectionTrackpadToken == lease

    fun send(action: Int, pos: Offset, hScroll: Float = 0f, vScroll: Float = 0f, buttons: Int = 0) {
        if (action == MotionEvent.ACTION_CANCEL) queue.discardPendingMoves()
        val moveKey = if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_HOVER_MOVE) gesture else null
        queue.submit(moveKey) {
            if (!matches(BridgeClient.remoteStatusFlow.value)) return@submit
            BridgeClient.transact(binder, BridgeProtocol.Tx.INJECT_REMOTE_TRACKPAD, oneway = true, writeArgs = {
                it.writeInt(action)
                it.writeFloat(pos.x)
                it.writeFloat(pos.y)
                it.writeFloat(hScroll)
                it.writeFloat(vScroll)
                it.writeInt(buttons)
                it.writeInt(displayId)
                it.writeLong(gesture)
                it.writeLong(lease)
            }) { Unit }
        }
    }

    companion object {
        fun create(remote: RemoteStreamStatus): ProjectionTrackpadPort? {
            if (!remote.hasActiveProjectionDesktop) return null
            val binder = BridgeClient.currentBinderFast() ?: return null
            return ProjectionTrackpadPort(binder, remote.desktopDisplayId, remote.projectionTrackpadToken)
        }
    }
}
