package io.github.lengsukq.opalcast

import io.github.lengsukq.opalcast.net.CastTargetGate
import io.github.lengsukq.opalcast.net.OpalCastClient
import io.github.lengsukq.opalcast.ui.CastSingleAppLaunch
import io.github.lengsukq.opalcast.ui.CastSingleAppTarget
import org.junit.Assert.*
import org.junit.Test

class CastSingleAppTargetTest {
    @Test fun targetKeepsExactCatalogComponentAndProfile() {
        val app = requireNotNull(CastSingleAppTarget.create("com.example.reader", ".Home\$Nested", 999, "Reader"))
        assertEquals(OpalCastClient.SESSION_ROLE_STANDALONE_APP, app.role)
        assertEquals("com.example.reader", app.packageName)
        assertEquals(".Home\$Nested", app.activityName)
        assertEquals(999, app.userId)
        assertEquals("the.package", CastSingleAppTarget.create("the.package", "", 0, "")?.label)
    }

    @Test fun invalidTargetCannotBecomeDesktopOrAnotherApplication() {
        assertNull(CastSingleAppTarget.create("", "", 0, ""))
        assertNull(CastSingleAppTarget.create("com.example/other", "", 0, ""))
        assertNull(CastSingleAppTarget.create("com.example", "other/.Home", 0, ""))
        assertNull(CastSingleAppTarget.create("com.example", ".Home", -1, ""))
    }

    @Test fun approvalTokenIsConsumedOnlyForInitialAttempt() {
        val app = requireNotNull(CastSingleAppTarget.create("com.example", "", 0, ""))
        val request = CastSingleAppLaunch.Request(app, "one-time")
        assertEquals("one-time", request.takeHandoverToken())
        assertEquals("", request.takeHandoverToken())
        assertEquals(app, request.target)
    }

    @Test fun fullscreenNeverClaimsOverAnotherCastEvenAtSameEndpoint() {
        val gate = CastTargetGate()
        val current = Any()
        val standalone = Any()
        val endpoint = "192.0.2.25:19878"
        assertTrue(gate.acquire(current, endpoint))
        assertFalse(gate.acquire(standalone, endpoint, exclusive = true))
        assertTrue(gate.hasActiveMedia())
        gate.release(current)
        assertTrue(gate.acquire(standalone, endpoint, exclusive = true))
        assertFalse(gate.acquire(current, endpoint))
        gate.release(standalone)
        assertTrue(gate.acquire(current, endpoint))
    }
}
