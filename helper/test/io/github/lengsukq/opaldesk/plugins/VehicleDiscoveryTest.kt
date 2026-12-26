package io.github.lengsukq.opaldesk.plugins

import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class VehicleDiscoveryTest {
    @Test fun carlinkIncludesUnnamedServiceAdvertisements() {
        for (uuid in listOf("2abcc850-9935-4f8a-ba84-123456789100", "0000fcfb-0000-1000-8000-00805f9b34fb")) {
            assertEquals(VehicleHint(Id.ICCOA, VehicleEvidence.SERVICE), vehicleHint(true, null, listOf(UUID.fromString(uuid)), false))
        }
        assertEquals(VehicleHint(Id.ICCOA, VehicleEvidence.NAME), vehicleHint(true, "Car-Link 02", emptyList(), false))
    }

    @Test fun classicCarAudioAndAccessoryServicesAreHints() {
        assertEquals(VehicleHint(Id.CARPLAY, VehicleEvidence.AUDIO_CLASS), vehicleHint(false, "Radio", emptyList(), true))
        assertEquals(VehicleHint(Id.CARPLAY, VehicleEvidence.SERVICE), vehicleHint(false, null,
            listOf(UUID.fromString("00000000-deca-fade-deca-deafdecacaff")), false))
        assertEquals(VehicleHint(Id.CARPLAY, VehicleEvidence.NAME), vehicleHint(false, "My CarPlay", emptyList(), false))
    }

    private fun peer(id: String, evidence: VehicleEvidence, label: String = id, needsBond: Boolean = false) =
        VehicleCandidate(VehicleHint(Id.CARPLAY, evidence), id, label, needsBond)

    @Test fun strongestObservationSurvivesButCurrentNameAndBondStatusStillUpdate() {
        val peers = mutableMapOf<String, VehicleCandidate>()
        val service = peer("receiver", VehicleEvidence.SERVICE, "Family car", needsBond = true)
        rememberVehicleCandidate(peers, service)
        rememberVehicleCandidate(peers, peer("receiver", VehicleEvidence.AUDIO_CLASS, Id.CARPLAY.value))
        val merged = peers.values.single()
        assertEquals(VehicleEvidence.SERVICE, merged.hint.evidence)
        assertEquals("Family car", merged.label)
        assertFalse(merged.needsBond)
    }

    @Test fun lateProtocolHintsTakePrecedenceWithoutRemovingManualFallbacks() {
        val peers = mutableMapOf<String, VehicleCandidate>()
        repeat(16) { rememberVehicleCandidate(peers, peer("speaker$it", VehicleEvidence.AUDIO_CLASS)) }
        rememberVehicleCandidate(peers, peer("by_name", VehicleEvidence.NAME))
        rememberVehicleCandidate(peers, peer("by_service", VehicleEvidence.SERVICE))
        rememberVehicleCandidate(peers, peer("extra_speaker", VehicleEvidence.AUDIO_CLASS))
        val ranked = rankedVehicleCandidates(peers.values)
        assertEquals(16, ranked.size)
        assertEquals("by_service", ranked.first().address)
        assertEquals("by_name", ranked[1].address)
        assertEquals(14, ranked.count { it.hint.evidence == VehicleEvidence.AUDIO_CLASS })
    }

    @Test fun unrelatedDevicesAndWrongTransportsStayQuiet() {
        assertNull(vehicleHint(false, "Headphones", emptyList(), false))
        assertNull(vehicleHint(true, "CarPlay", emptyList(), false))
        assertNull(vehicleHint(false, "ICCOA", emptyList(), false))
        assertNull(vehicleHint(true, null, emptyList(), false))
    }
}
