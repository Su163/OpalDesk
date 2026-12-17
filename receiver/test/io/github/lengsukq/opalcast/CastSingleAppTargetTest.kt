package io.github.lengsukq.opalcast

import android.net.Network
import io.github.lengsukq.opalcast.net.CastTargetGate
import io.github.lengsukq.opalcast.net.UsbTetherDiscovery
import io.github.lengsukq.opalcast.net.OpalCastClient
import io.github.lengsukq.opalcast.net.OpalCastUdpReceiver
import io.github.lengsukq.opalcast.ui.CastSingleAppLaunch
import io.github.lengsukq.opalcast.ui.CastSingleAppRoute
import io.github.lengsukq.opalcast.ui.CastSingleAppTarget
import java.io.IOException
import java.net.DatagramSocket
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
        val request = CastSingleAppLaunch.Request(app, CastSingleAppRoute.NetworkCast, "one-time")
        assertEquals("one-time", request.takeHandoverToken())
        assertEquals("", request.takeHandoverToken())
        assertEquals(app, request.target)
    }

    @Test fun usbAdbNeverResolvesAsNetworkOrChangesToTether() {
        fun select(online: Boolean, requireUsbTether: Boolean = false) = CastSingleAppRoute.select(
            usbAdbEndpoint = true,
            requireUsbTether = requireUsbTether,
            adbOnline = { online },
            tetherBinding = { error("ADB route cannot try a network") },
        )
        assertSame(CastSingleAppRoute.UsbAdb, select(online = true))
        assertNull(select(online = false))
        assertNull(select(online = true, requireUsbTether = true))
    }

    @Test fun tetherRetainsExactSocketBindingAndCertificateForCatalogAndPlayback() {
        val discovered = UsbTetherDiscovery.DeviceBinding(Network::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance(), "ab".repeat(32))
        val route = CastSingleAppRoute.select(false, true, { error("Not ADB") }, { discovered })
        assertEquals(CastSingleAppRoute.UsbTether(discovered), route)
        assertSame(discovered.network, route?.network)
        assertEquals(discovered.fingerprint, route?.fingerprint)
    }

    @Test fun explicitlySelectedTetherCannotFallBackToLan() {
        fun select(requireUsbTether: Boolean) =
            CastSingleAppRoute.select(false, requireUsbTether, { error("Not ADB") }, { null })
        assertNull(select(requireUsbTether = true))
        assertSame(CastSingleAppRoute.NetworkCast, select(requireUsbTether = false))
    }

    @Test fun failedTetherUdpBindingClosesSocketInsteadOfSwitchingInterfaces() {
        DatagramSocket(null).use { socket ->
            val offered = OpalCastUdpReceiver.bindSelectedNetwork(socket) { throw IOException("network lost") }
            assertNull(offered)
            assertTrue(socket.isClosed)
        }
        DatagramSocket(null).use { socket ->
            assertSame(socket, OpalCastUdpReceiver.bindSelectedNetwork(socket) { assertSame(socket, it) })
            assertFalse(socket.isClosed)
        }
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
