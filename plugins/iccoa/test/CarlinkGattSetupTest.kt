package io.github.lengsukq.opaldesk.extensions.iccoa

import org.junit.Assert.*
import org.junit.Test

class CarlinkGattSetupTest {
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private var retries = 0
    private var discoveries = 0
    private val errors = mutableListOf<String>()
    private var bond = CarlinkBond.NONE
    private val link = CarlinkGattSetup(
        schedule = { ms, action -> timers.add(ms to action) },
        reconnect = { retries++ },
        discover = { discoveries++ },
        fail = { errors.add(it) },
        bondState = { bond },
    )

    @Test fun noMtuCallbackStillDiscoversAndSubscribesExactlyOnce() {
        link.connecting()
        link.connected { true }
        assertEquals(2500L, timers.last().first)
        timers.last().second()
        link.mtuComplete()
        assertEquals(CarlinkGattSetup.UNBONDED_SETTLE_MS, timers.last().first)
        timers.last().second()
        assertEquals(1, discoveries)
        assertTrue(link.servicesReady())
        assertFalse(link.servicesReady())
        assertTrue(link.subscribed())
        assertFalse(link.subscribed())
        timers.toList().forEach { it.second() }
        assertEquals(0, retries)
        assertTrue(errors.isEmpty())
    }

    @Test fun immediateMtuRejectionAndNormalCallbackBothMakeProgress() {
        for (accepted in listOf(false, true)) {
            var calls = 0
            val actions = mutableListOf<() -> Unit>()
            val connection = CarlinkGattSetup({ _, action -> actions += action }, { fail() }, { calls++ }, { fail(it) },
                { CarlinkBond.NONE })
            connection.connecting()
            connection.connected { accepted }
            assertEquals(0, calls)
            connection.mtuComplete()
            actions.last()()
            assertEquals(1, calls)
        }
    }

    @Test fun stalledLinkRetriesOnceAndIgnoresOldGeneration() {
        link.connecting()
        val first = timers.last().second
        first()
        link.connected { fail(); false }
        timers.last().second()
        link.connecting()
        first()
        assertTrue(errors.isEmpty())
        timers.last().second()
        assertEquals(1, retries)
        assertEquals(listOf("ble_connect_timeout"), errors)
    }

    @Test fun transientDisconnectReopensBeforePairingOnly() {
        link.connecting()
        link.linkFailed("ble_link_133")
        timers.last().second()
        link.connecting()
        link.connected { false }
        timers.last().second()
        assertTrue(link.servicesReady())
        assertTrue(link.subscribed())
        link.linkFailed("ble_link_8")
        assertEquals(listOf("ble_link_8"), errors)
        assertEquals(1, retries)
    }

    @Test fun missingServiceCallbackIsDistinctFromMissingSubscription() {
        for (services in listOf(false, true)) {
            val connection = CarlinkGattSetup({ ms, action -> timers.add(ms to action) },
                { fail() }, {}, { errors.add(it) }, { CarlinkBond.NONE })
            connection.connecting()
            connection.connected { false }
            timers.last().second()
            if (services) connection.servicesReady()
            timers.last().second()
            assertFalse(connection.subscribed())
        }
        assertEquals(listOf("ble_services_timeout","ble_subscribe_timeout"), errors)
    }

    @Test fun defaultCarlinkRouteDoesNotWaitForDescriptorEvenWhenPresent() {
        link.connecting()
        link.connected { false }
        timers.last().second()
        assertTrue(link.servicesReady())
        var ready = 0
        link.notificationsEnabled(remoteSubscription(emptyMap()), "CCCD", { fail("unexpected CCCD write") }) { ready++ }
        timers.last().second()
        assertFalse(link.subscribed())
        assertEquals(1, ready)
        assertTrue(errors.isEmpty())
        assertFalse(remoteSubscription(mapOf(REMOTE_CCCD to "false")))
    }

    @Test fun optionalRemoteSubscriptionWaitsForConfirmation() {
        link.connecting()
        link.connected { false }
        timers.last().second()
        assertTrue(link.servicesReady())
        var writes = 0
        val remote = remoteSubscription(mapOf(REMOTE_CCCD to "true"))
        link.notificationsEnabled(remote, "CCCD", { writes++ }) {
            fail("pairing before confirmation")
        }
        assertEquals(1, writes)
        assertTrue(link.subscribed())
        assertFalse(link.subscribed())
        timers.last().second()
        assertTrue(errors.isEmpty())
    }

    @Test fun absentDescriptorStillUsesLocalNotifications() {
        link.connecting()
        link.connected { false }
        timers.last().second()
        assertTrue(link.servicesReady())
        var ready = false
        link.notificationsEnabled<String>(true, null, { fail() }) { ready = true }
        assertTrue(ready)
        timers.last().second()
        assertTrue(errors.isEmpty())
    }

    @Test fun bondingWaitsThenUsesBondedSettleDelay() {
        bond = CarlinkBond.BONDING
        link.connecting()
        link.connected { false }
        repeat(3) {
            assertEquals(CarlinkGattSetup.BOND_POLL_MS, timers.last().first)
            timers.last().second()
        }
        assertEquals(0, discoveries)
        bond = CarlinkBond.BONDED
        timers.last().second()
        assertEquals(CarlinkGattSetup.BONDED_SETTLE_MS, timers.last().first)
        timers.last().second()
        assertEquals(1, discoveries)
        assertTrue(errors.isEmpty())
    }

    @Test fun outstandingDiscoveryIsInvalidatedButNeverOverlapped() {
        link.connecting()
        link.connected { false }
        timers.last().second()
        assertEquals(1, discoveries)
        link.databaseChanged()
        assertEquals(1, discoveries)
        assertFalse(link.servicesReady())
        assertEquals(2, discoveries)
        assertTrue(link.servicesReady())
        assertTrue(link.subscribed())
    }

    @Test fun serviceChangeAfterReadyReopensOnceRatherThanReuseStalePorts() {
        link.connecting()
        link.connected { false }
        timers.last().second()
        assertTrue(link.servicesReady())
        assertTrue(link.subscribed())
        assertTrue(link.ready())
        link.databaseChanged()
        assertFalse(link.ready())
        assertFalse(link.servicesReady())
        assertFalse(link.subscribed())
        timers.last().second()
        assertEquals(1, retries)
        link.connecting()
        link.connected { false }
        timers.last().second()
        assertTrue(link.servicesReady())
        assertTrue(link.subscribed())
        link.databaseChanged()
        assertFalse(link.ready())
        assertEquals(listOf("ble_services"), errors)
        assertEquals(1, retries)
    }

    @Test fun indefinitelyBondingStopsAndDoesNotDiscover() {
        bond = CarlinkBond.BONDING
        link.connecting()
        link.connected { false }
        repeat(CarlinkGattSetup.MAX_BOND_POLLS) { timers.last().second() }
        assertEquals(listOf("ble_services_timeout"), errors)
        assertEquals(0, discoveries)
        assertEquals(0, retries)
    }
}
