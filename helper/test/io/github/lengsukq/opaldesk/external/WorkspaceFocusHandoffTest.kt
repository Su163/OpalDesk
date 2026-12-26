package io.github.lengsukq.opaldesk.external

import android.view.MotionEvent
import org.junit.Assert.*
import org.junit.Test

class WorkspaceFocusHandoffTest {
    @Test fun remoteFocusTransferPreservesOnlyCurrentContactTails() {
        val focus = WorkspaceFocusHandoff()
        assertFalse(focus.canContinue(1000))
        assertFalse(focus.windowFocusChanged(true, 1000))
        assertTrue(focus.phoneFocused)
        assertTrue(focus.windowFocusChanged(false, 1037))
        assertFalse(focus.phoneFocused)
        assertTrue(focus.canContinue(1144))
        assertTrue(WorkspaceFocusHandoff.eventAllowed(true, MotionEvent.ACTION_MOVE, true))
        assertTrue(WorkspaceFocusHandoff.eventAllowed(true, MotionEvent.ACTION_UP, true))
        assertFalse(WorkspaceFocusHandoff.eventAllowed(true, MotionEvent.ACTION_UP, false))
        assertFalse(WorkspaceFocusHandoff.packetAllowed(true, MotionEvent.ACTION_DOWN))
        assertFalse(WorkspaceFocusHandoff.packetAllowed(true, MotionEvent.ACTION_HOVER_MOVE))
        assertFalse(WorkspaceFocusHandoff.packetAllowed(true, MotionEvent.ACTION_SCROLL))
        assertTrue(WorkspaceFocusHandoff.packetAllowed(true, MotionEvent.ACTION_CANCEL))
        assertTrue(focus.acceptProof(focus.version, true, 1160))
        assertTrue(focus.canContinue(1200))
    }

    @Test fun unrelatedUnknownOrExpiredFocusCancelsInsteadOfOpeningNewInput() {
        val focus = WorkspaceFocusHandoff()
        focus.windowFocusChanged(true, 1000)
        focus.windowFocusChanged(false, 1037)
        assertFalse(focus.acceptProof(focus.version, false, 1157))
        assertFalse(focus.canContinue(1160))
        assertFalse(focus.windowFocusChanged(false, 1160))
        focus.windowFocusChanged(true, 1170)
        focus.windowFocusChanged(false, 1200)
        assertFalse(focus.canContinue(1200 + WorkspaceFocusHandoff.PROOF_TIMEOUT_MS + 1))
        assertFalse(focus.acceptProof(focus.version, true, 2800))
    }

    @Test fun regainedPhoneFocusOrRevocationInvalidatesOldProof() {
        val focus = WorkspaceFocusHandoff()
        focus.windowFocusChanged(true, 1000)
        focus.windowFocusChanged(false, 1037)
        val oldProof = focus.version
        focus.windowFocusChanged(true, 1144)
        assertTrue(focus.phoneFocused)
        assertFalse(focus.acceptProof(oldProof, false, 1200))
        assertTrue(WorkspaceFocusHandoff.packetAllowed(false, MotionEvent.ACTION_DOWN))
        focus.windowFocusChanged(false, 1300)
        val revokedProof = focus.version
        focus.revoke()
        assertFalse(focus.acceptProof(revokedProof, true, 1450))
        assertFalse(focus.canContinue(1451))
    }
}
