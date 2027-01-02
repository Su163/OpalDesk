package io.github.lengsukq.opaldesk.ui

import android.content.Context
import android.content.Intent
import android.media.MediaRouter2
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.changeCastAudioDestination
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge
import io.github.lengsukq.opaldesk.plugins.ProjectionConnectionService
import io.github.lengsukq.opaldesk.prefs.AudioSlotRevision
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource

/** Local Android playback is not the same as forcing a speaker, muting, or granting a new capture scope. */
internal enum class CastDestinationContext {
    OPALCAST, CARLINK, SLOT_PREFERENCE, SYSTEM_MANAGED;

    companion object {
        fun resolve(native: Boolean, plugin: String?, pluginDesktop: Boolean, gameStream: Boolean,
                    external: Boolean): CastDestinationContext = when {
            plugin == "iccoa" -> CARLINK
            plugin != null || pluginDesktop || gameStream -> SYSTEM_MANAGED
            native -> OPALCAST
            external -> SYSTEM_MANAGED
            else -> SLOT_PREFERENCE
        }
    }
}

@Composable
internal fun CastAudioDestinationControls(showWiredPreferences: Boolean = false) {
    val context = LocalContext.current
    val remote by BridgeClient.remoteStatusFlow.collectAsState()
    val projection by ProjectionConnectionService.status.collectAsState()
    val display by ExternalTrackpadBridge.sessionFlow.collectAsState()
    val slots by ProfileConfigStore.stateFlow.collectAsState()
    val grant = AudioSlotRevision(slots.activeSlotId, slots.loadRevision)
    val keepLocal = slots.workingConfig.displayPreferences.castAudioOnPhone
    val target = CastDestinationContext.resolve(remote.connected, projection.id?.value?.takeIf { projection.active },
        remote.hasActiveProjectionDesktop, remote.moonlightActive, display.isPhysicalActive)
    var busy by remember(grant) { mutableStateOf(false) }
    OpalText(stringResource(R.string.cast_destination_title), fontSize = 13.sp)
    if (target != CastDestinationContext.SYSTEM_MANAGED) {
        OpalText(stringResource(R.string.cast_destination_slot, slots.workingConfig.name), fontSize = 12.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(
            options = listOf(stringResource(R.string.cast_destination_receiver), stringResource(R.string.cast_destination_phone)),
            selectedIndex = if (keepLocal) 1 else 0,
            disabledIndices = if (busy) setOf(0, 1) else emptySet(),
            onSelect = { choice ->
                val local = choice == 1
                if (!busy && local != keepLocal) {
                    busy = true
                    BridgeClient.changeCastAudioDestination(context, grant, local) { ok ->
                        busy = false
                        val notice = when {
                            !ok -> R.string.settings_force_phone_speaker_toast_failed
                            !local && target == CastDestinationContext.CARLINK -> R.string.cast_destination_car_saved
                            else -> null
                        }
                        if (notice != null) Toast.makeText(context, notice, Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )
        OpalText(stringResource(R.string.cast_destination_hint), fontSize = 12.sp, color = OpalPalette.TextSecondary)
        if (target == CastDestinationContext.CARLINK) {
            OpalText(stringResource(R.string.cast_destination_car_hint), fontSize = 12.sp, color = OpalPalette.TextSecondary)
        }
    } else {
        OpalText(stringResource(R.string.cast_destination_unsupported), fontSize = 12.sp, color = OpalPalette.TextSecondary)
    }
    if (showWiredPreferences && display.isPhysicalActive && !display.isWirelessDisplay) HostAudioPreferenceSelector()
    OpalButton(label = stringResource(R.string.cast_destination_system_picker), filled = false, compact = true,
        onClick = {
            if (!openMediaOutputPicker(context)) Toast.makeText(context,
                R.string.cast_destination_picker_unavailable, Toast.LENGTH_SHORT).show()
        })
}

/** Android owns the A2DP/media route. Never use the call/SCO device API to select a media output. */
internal fun openMediaOutputPicker(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= 34 && runCatching {
            MediaRouter2.getInstance(context).showSystemOutputSwitcher()
        }.getOrDefault(false)) return true
    return listOf(Settings.ACTION_SOUND_SETTINGS, Settings.ACTION_BLUETOOTH_SETTINGS).any { action ->
        runCatching {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }
}
