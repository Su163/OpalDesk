package io.github.lengsukq.opaldesk.plugins

import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import java.util.UUID

internal enum class VehicleEvidence(val priority: Int) { AUDIO_CLASS(0), NAME(1), SERVICE(2) }
internal data class VehicleHint(val plugin: Id, val evidence: VehicleEvidence)
internal data class VehicleCandidate(val hint: VehicleHint, val address: String, val label: String, val needsBond: Boolean) {
    val plugin get() = hint.plugin
    val key get() = plugin.value + ":" + address
}

private val carlinkName = Regex("iccoa|car[ _-]?link", RegexOption.IGNORE_CASE)
private val carlinkServices = setOf("2abcc850-9935-4f8a-ba84-123456789100", "0000fcfb-0000-1000-8000-00805f9b34fb")
private val carplayServices = setOf("00000000-deca-fade-deca-deafdecacaff", "2d8d2466-e14d-451c-88bc-7301abea291a")
private const val MAX_NEARBY = 16

/** Neither a service listing nor a name is authenticated. Both require the user's explicit selection. */
internal fun vehicleHint(ble: Boolean, name: String?, services: Collection<UUID>, carAudio: Boolean): VehicleHint? {
    val supportedServices = if (ble) carlinkServices else carplayServices
    val nameMatches = if (ble) name.orEmpty().contains(carlinkName) else name.orEmpty().contains("carplay", true)
    val evidence = when {
        services.any { it.toString() in supportedServices } -> VehicleEvidence.SERVICE
        nameMatches -> VehicleEvidence.NAME
        !ble && carAudio -> VehicleEvidence.AUDIO_CLASS
        else -> return null
    }
    return VehicleHint(if (ble) Id.ICCOA else Id.CARPLAY, evidence)
}

/** One row per plugin/peer. Later name/class reports must not erase a service hint or crowd one out. */
internal fun rememberVehicleCandidate(peers: MutableMap<String, VehicleCandidate>, next: VehicleCandidate) {
    val old = peers[next.key]
    if (old != null) {
        val stronger = if (old.hint.evidence.priority > next.hint.evidence.priority) old.hint else next.hint
        val label = next.label.takeUnless { it == next.plugin.value } ?: old.label
        peers[next.key] = next.copy(hint = stronger, label = label)
        return
    }
    if (peers.size >= MAX_NEARBY) {
        val weakest = peers.values.minByOrNull { it.hint.evidence.priority } ?: return
        if (next.hint.evidence.priority <= weakest.hint.evidence.priority) return
        peers.remove(weakest.key)
    }
    peers[next.key] = next
}

internal fun rankedVehicleCandidates(peers: Collection<VehicleCandidate>): List<VehicleCandidate> =
    peers.sortedWith(compareByDescending<VehicleCandidate> { it.hint.evidence.priority }
        .thenBy { it.label }.thenBy { it.key })
