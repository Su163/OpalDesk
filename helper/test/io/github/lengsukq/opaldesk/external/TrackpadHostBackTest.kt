package io.github.lengsukq.opaldesk.external

import io.github.lengsukq.opaldesk.ui.OpalModalPortalController
import org.junit.Assert.*
import org.junit.Test

class TrackpadHostBackTest {
    @Test fun hostModalConsumesBackBeforeFocusedWindowEvenWithNoWindow() {
        val navigation = ExternalNavigationController()
        val portal = OpalModalPortalController()
        var dismissed = 0
        var forwarded = 0
        portal.upsert("first-setup", true, { dismissed++; portal.remove("first-setup") }, {})
        navigation.hostModalBack = portal::dismissTop
        assertTrue(navigation.dispatchTrackpadBack { forwarded++ })
        assertEquals(1, dismissed)
        assertEquals(0, forwarded)
        assertFalse(portal.hasOpenModal)
        assertFalse(navigation.dispatchTrackpadBack { forwarded++ })
        assertEquals(1, forwarded)
    }

    @Test fun nonDismissibleModalConsumesBackWithoutLeakingToUnderlyingApps() {
        val navigation = ExternalNavigationController()
        val portal = OpalModalPortalController()
        portal.upsert("saving", false, { fail("must not dismiss") }, {})
        navigation.hostModalBack = portal::dismissTop
        assertTrue(navigation.dispatchTrackpadBack { fail("must not forward") })
        assertTrue(portal.hasOpenModal)
    }

    @Test fun absentHostHandlerDoesNotChangeNormalWindowBack() {
        val navigation = ExternalNavigationController()
        var forwarded = 0
        assertFalse(navigation.dispatchTrackpadBack { forwarded++ })
        assertEquals(1, forwarded)
    }
}
