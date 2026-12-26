package io.github.lengsukq.opaldesk.external

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.view.MotionEvent
import android.view.Surface
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol

/** Source identity is from the output owner, never a user-entered or guessed display ID. */
internal data class PhonePreviewTarget(val displayId: Int, val sourceToken: Long = 0L,
    // Source-change signal only. Never use a status hint to size or map actual pixels.
    val geometryHint: PhoneOutputSize? = null)
internal data class PhonePreviewLease(val id: Long, val frame: PhoneOutputFrame) { val size get() = frame.size }

internal class PhoneOutputPreviewPort(private val service: IBinder) {
    // Retained for the entire lease; if the client dies the daemon closes the mirror/input.
    private val owner = Binder()

    /** Read source geometry before exposing a buffer to the producer. No capture or input yet. */
    fun geometry(target: PhonePreviewTarget): PhoneOutputFrame? {
        if (target.displayId <= 0 || !BridgeClient.isCurrentBinderFast(service)) return null
        return BridgeClient.transact(service, BridgeProtocol.Tx.PHONE_OUTPUT_PREVIEW, oneway = false, writeArgs = {
            it.writeInt(GEOMETRY); it.writeInt(target.displayId); it.writeLong(target.sourceToken)
        }) { if (it.dataAvail() >= 4 && it.readInt() == 1) readFrame(it) else null }
    }

    fun open(target: PhonePreviewTarget, surface: Surface): PhonePreviewLease? {
        if (target.displayId <= 0 || !surface.isValid || !BridgeClient.isCurrentBinderFast(service)) return null
        return BridgeClient.transact(service, BridgeProtocol.Tx.PHONE_OUTPUT_PREVIEW, oneway = false, writeArgs = {
            it.writeInt(OPEN)
            it.writeInt(target.displayId)
            it.writeLong(target.sourceToken)
            surface.writeToParcel(it,0)
            it.writeStrongBinder(owner)
        }) {
            if (it.dataAvail() < 4 || it.readInt() != 1 || it.dataAvail() < 20) return@transact null
            val id = it.readLong()
            val frame = readFrame(it) ?: return@transact null
            PhonePreviewLease(id,frame).takeIf { lease -> lease.id > 0 }
        }
    }

    fun touch(lease: PhonePreviewLease, motion: MotionEvent): Boolean =
        BridgeClient.isCurrentBinderFast(service) && BridgeClient.transact(service,
            BridgeProtocol.Tx.PHONE_OUTPUT_PREVIEW, oneway = false, writeArgs = {
                it.writeInt(TOUCH); it.writeLong(lease.id); motion.writeToParcel(it,0)
            }) { it.dataAvail() >= 4 && it.readInt() == 1 } == true

    data class Status(val phase: Int,val outputFocused: Boolean = false)

    fun status(lease: PhonePreviewLease): Status = if (!BridgeClient.isCurrentBinderFast(service)) Status(CLOSED) else
        BridgeClient.transact(service,BridgeProtocol.Tx.PHONE_OUTPUT_PREVIEW,oneway = false,writeArgs = {
            it.writeInt(STATUS); it.writeLong(lease.id)
        }) {
            val phase = if (it.dataAvail() >= 4) it.readInt() else CLOSED
            Status(phase,it.dataAvail() >= 4 && it.readInt() == 1)
        } ?: Status(CLOSED)

    fun stop(lease: PhonePreviewLease) {
        BridgeClient.transact(service,BridgeProtocol.Tx.PHONE_OUTPUT_PREVIEW,oneway = false,writeArgs = {
            it.writeInt(STOP); it.writeLong(lease.id)
        }) { Unit }
    }

    companion object {
        private const val OPEN = 1
        private const val STOP = 2
        private const val TOUCH = 3
        private const val STATUS = 4
        private const val DISCOVER = 5
        private const val GEOMETRY = 6
        private const val SINGLE_APP = 1

        private fun readFrame(reply: Parcel): PhoneOutputFrame? {
            if (reply.dataAvail() < 12) return null
            val size = PhoneOutputSize(reply.readInt(),reply.readInt())
            val rotation = reply.readInt() // Already applied to the frame. Do not rotate touch twice.
            return PhoneOutputFrame(size,rotation).takeIf { size.width >= 2 && size.height >= 2 }
        }
        const val CLOSED = 0
        const val WAITING = 1
        const val READY = 2

        fun connect() = BridgeClient.currentBinderFast()?.let(::PhoneOutputPreviewPort)
        fun soleStandalone(expectedPackage: String): PhonePreviewTarget? {
            if (expectedPackage.isBlank()) return null
            val service = BridgeClient.currentBinderFast() ?: return null
            return BridgeClient.transact(service,BridgeProtocol.Tx.PHONE_OUTPUT_PREVIEW,oneway = false,writeArgs = {
                it.writeInt(DISCOVER); it.writeInt(SINGLE_APP); it.writeString(expectedPackage)
            }) {
                if (it.dataAvail() < 12) return@transact null
                val id = it.readInt()
                val token = it.readLong()
                if (id > 0 && token < 0) PhonePreviewTarget(id,token) else null
            }
        }
    }
}
