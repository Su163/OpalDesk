package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.adb.BootstrapBinderObservation
import io.github.lengsukq.opaldesk.adb.rootIdentityEvidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BootstrapBinderObservationTest {
    @Test fun onlyStructuredCredentialFieldsAreExported() {
        val evidence = rootIdentityEvidence("root", "OPALDESK_ROOT_IDENTITY_REJECT phase=pre-exec " +
            "frameworkShellUid=true failures=[CAP_EFF, NO_NEW_PRIVS] shellContext=false\nprivate content")
        assertEquals("BOOTSTRAP_IDENTITY source=root phase=pre-exec failedFields=CAP_EFF, NO_NEW_PRIVS frameworkShellUid=true", evidence)
        val empty = rootIdentityEvidence("root", "OPALDESK_SETCON_FAILED /restricted/name")
        assertEquals("BOOTSTRAP_IDENTITY source=root phase=unknown failedFields=unknown frameworkShellUid=unknown", empty)
    }

    @Test fun noCandidateAndStaleReadyCandidateCannotProduceSuccess() {
        val probe = BootstrapBinderObservation()
        assertFalse(probe.observe(false, true, false, true, false))
        assertTrue(probe.summary("wireless", false, false, 12_000).contains("stage=no_current_binder"))
        assertFalse(probe.observe(true, true, true, true, false))
        assertTrue(probe.summary("wireless", false, false, 12_000).contains("stage=previous_only"))
    }

    @Test fun candidateMustRemainCurrentAndReadyAndNotRequireRestart() {
        val probe = BootstrapBinderObservation()
        assertFalse(probe.observe(true, false, false, true, false))
        assertFalse(probe.observe(true, false, true, false, false))
        assertTrue(probe.summary("root", true, true, 42).contains("stage=fresh_not_ready"))
        assertFalse(probe.observe(true, false, true, true, true))
        assertTrue(probe.summary("root", true, true, 42).contains("stage=fresh_restart_required"))
        assertTrue(probe.observe(true, false, true, true, false))
        assertTrue(probe.summary("root", true, false, 42).contains("stage=verified samples=4"))
        assertFalse(probe.observe(true, true, true, true, false))
    }
}
