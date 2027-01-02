package io.github.lengsukq.opaldesk

import android.content.Context
import android.os.IBinder
import io.github.lengsukq.opaldesk.prefs.AudioSlotRevision
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.persistCastAudioDestination
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol

internal fun BridgeClient.sendCastAudioDestination(svc: IBinder, keepLocal: Boolean): Boolean =
    transact(svc, BridgeProtocol.Tx.SET_CAST_AUDIO_DESTINATION, oneway = false,
        writeArgs = { it.writeInt(if (keepLocal) 1 else 0) }) { it.readInt() == 1 } ?: false

/** Offline selections are slot preferences; a live selection must be accepted by the same engine. */
internal fun BridgeClient.changeCastAudioDestination(
    context: Context, grant: AudioSlotRevision, keepLocal: Boolean, onDone: (Boolean) -> Unit,
) {
    val app = context.applicationContext
    val binder = currentBinderFast()
    if (binder == null) {
        onDone(ProfileConfigStore.persistCastAudioDestination(app, grant, keepLocal))
        return
    }
    desktopControlExec.execute {
        val selected = grant.matches(ProfileConfigStore.stateFlow.value)
        val applied = selected && currentBinderFast() === binder && sendCastAudioDestination(binder, keepLocal)
        val saved = applied && currentBinderFast() === binder &&
            ProfileConfigStore.persistCastAudioDestination(app, grant, keepLocal)
        if (applied && !saved && currentBinderFast() === binder) {
            sendCastAudioDestination(binder, ProfileConfigStore.workingConfig.displayPreferences.castAudioOnPhone)
        }
        mainHandler.post { onDone(saved) }
    }
}
