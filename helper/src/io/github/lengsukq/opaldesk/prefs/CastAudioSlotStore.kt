package io.github.lengsukq.opaldesk.prefs

import android.content.Context

/** An ID can be reused after A → B → A or a reload; an old acknowledgement must not win. */
internal data class AudioSlotRevision(val id: Int, val revision: Long) {
    fun matches(state: ProfileStoreState) =
        state.activeSlotId == id && state.workingConfig.id == id && state.loadRevision == revision
}

internal fun ProfileConfigStore.persistCastAudioDestination(ctx: Context?, grant: AudioSlotRevision, keepLocal: Boolean): Boolean {
    hydrate(ctx)
    return synchronized(lock) {
        if (!grant.matches(stateFlow.value)) return@synchronized false
        persistSlotDisplayPreferences(ctx) { it.copy(castAudioOnPhone = keepLocal) }
        true
    }
}
