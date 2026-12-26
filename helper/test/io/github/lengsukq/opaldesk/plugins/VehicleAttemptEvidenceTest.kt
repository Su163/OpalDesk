package io.github.lengsukq.opaldesk.plugins

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import io.github.lengsukq.opaldesk.plugins.VehicleAttemptEvidence.*
import org.junit.Assert.*
import org.junit.Test

class VehicleAttemptEvidenceTest {
    @Test fun shortLivedAttemptKeepsActualStageAndListSizeAfterUiResets() {
        val evidence = VehicleAttemptEvidence()
        evidence.stage(State.SCANNING, "")
        evidence.selected(8, Selection.MANUAL)
        evidence.stage(State.JOINING, "RFCOMM")
        evidence.stage(State.AUTHENTICATING, "iAP2")
        val end = evidence.finish()
        assertEquals(State.AUTHENTICATING, end.last)
        assertEquals("iAP2", end.stage)
        assertEquals("selection=MANUAL atSelect=8 networkRequest=NONE localStop=NONE", end.fields())
        evidence.stage(State.STREAMING, "AirPlay")
        evidence.requested(NetworkRequest.WIFI)
        assertEquals(end, evidence.finish())
    }

    @Test fun localStopAndRequestedTransportAreExplicitButUntrustedDetailsAreNotStored() {
        val evidence = VehicleAttemptEvidence()
        evidence.stage(State.PAIRING, "trust:private-id")
        evidence.selected(Int.MAX_VALUE, Selection.NEARBY)
        evidence.requested(NetworkRequest.DIRECT)
        evidence.stopping(LocalStop.SERVICE_DESTROYED)
        val end = evidence.finish()
        assertEquals("", end.stage)
        assertFalse(end.toString().contains("private"))
        assertEquals(999, end.candidates)
        assertEquals(NetworkRequest.DIRECT, end.networkRequest)
        assertEquals(LocalStop.SERVICE_DESTROYED, end.localStop)
    }
}
