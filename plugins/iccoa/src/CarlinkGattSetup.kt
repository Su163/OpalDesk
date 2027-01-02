package io.github.lengsukq.opaldesk.extensions.iccoa

internal enum class CarlinkBond { UNKNOWN, NONE, BONDING, BONDED }

/** All transitions run on the same handler as the Android GATT callbacks. */
internal class CarlinkGattSetup(
    private val schedule: (Long, () -> Unit) -> Unit,
    private val reconnect: () -> Unit,
    private val discover: () -> Unit,
    private val fail: (String) -> Unit,
    private val bondState: () -> CarlinkBond,
) {
    private enum class Stage { IDLE, CONNECT, RETRY, MTU, BOND_SETTLE, SERVICES, WAIT_TABLE, SUBSCRIBE, READY, FAILED }
    private var stage = Stage.IDLE
    private var retried = false
    private var tableRetries = 0
    private var serviceChanges = 0
    private var invalidatedDiscovery = false
    private var bondPolls = 0
    private var generation = 0

    private fun enter(next: Stage, delay: Long, timeout: () -> Unit) {
        stage = next
        val token = ++generation
        schedule(delay) { if (stage == next && generation == token) timeout() }
    }

    fun connecting() {
        check(stage == Stage.IDLE || stage == Stage.RETRY)
        invalidatedDiscovery = false
        bondPolls = 0
        enter(Stage.CONNECT, if (retried) 20000L else 12000L) { linkFailed("ble_connect_timeout") }
    }

    fun linkFailed(code: String) {
        if (stage == Stage.RETRY || stage == Stage.FAILED) return
        if (!retried && stage == Stage.CONNECT) {
            reopen(800)
        } else {
            stage = Stage.FAILED
            fail(code)
        }
    }

    private fun reopen(delay: Long) {
        retried = true
        enter(Stage.RETRY, delay, reconnect)
    }

    fun connected(requestMtu: () -> Boolean) {
        if (stage != Stage.CONNECT) return
        enter(Stage.MTU, 2500, ::mtuComplete)
        if (!requestMtu()) mtuComplete()
    }

    fun mtuComplete() {
        if (stage != Stage.MTU) return
        settleBond()
    }

    /** Never initiate bonding or delay indefinitely. A bonded link may finish encryption after CONNECTED. */
    private fun settleBond() {
        val bond = bondState()
        if (bond == CarlinkBond.BONDING) {
            if (bondPolls++ >= MAX_BOND_POLLS) return linkFailed("ble_services_timeout")
            enter(Stage.BOND_SETTLE, BOND_POLL_MS, ::settleBond)
            return
        }
        enter(Stage.BOND_SETTLE, if (bond == CarlinkBond.BONDED) BONDED_SETTLE_MS else UNBONDED_SETTLE_MS) {
            val current = bondState()
            if (current == CarlinkBond.BONDING || (current == CarlinkBond.BONDED && bond != current)) settleBond()
            else requestTable()
        }
    }

    private fun requestTable() {
        invalidatedDiscovery = false
        enter(Stage.SERVICES, 12000) { linkFailed("ble_services_timeout") }
        discover()
    }

    /** An invalidation arriving during discovery must not accept the superseded table. */
    fun servicesReady(problem: String? = null, retryIncomplete: Boolean = false): Boolean {
        if (stage != Stage.SERVICES) return false
        if (invalidatedDiscovery) {
            requestTable()
            return false
        }
        if (problem != null) {
            if (!retryIncomplete || tableRetries == TABLE_RETRY_DELAYS.size) {
                linkFailed(problem)
            } else {
                val delay = TABLE_RETRY_DELAYS[tableRetries++]
                if (tableRetries == TABLE_RETRY_DELAYS.size && !retried) reopen(delay)
                else enter(Stage.WAIT_TABLE, delay, ::requestTable)
            }
            return false
        }
        enter(Stage.SUBSCRIBE, 8000) { linkFailed("ble_subscribe_timeout") }
        return true
    }

    /** Abort stale writes/subscriptions. A fresh GATT client isolates callbacks from the invalid table. */
    fun databaseChanged() {
        when (stage) {
            Stage.IDLE, Stage.CONNECT, Stage.RETRY, Stage.FAILED -> return
            else -> Unit
        }
        if (++serviceChanges > MAX_SERVICE_CHANGES) return linkFailed("ble_services")
        when (stage) {
            Stage.SERVICES -> invalidatedDiscovery = true
            Stage.WAIT_TABLE -> requestTable()
            Stage.SUBSCRIBE, Stage.READY -> {
                if (!retried) reopen(UNBONDED_SETTLE_MS) else linkFailed("ble_services")
            }
            else -> Unit
        }
    }

    fun awaitingServices() = stage == Stage.SERVICES
    fun ready() = stage == Stage.READY

    fun <T : Any> notificationsEnabled(
        remote: Boolean, descriptor: T?, writeRemote: (T) -> Unit, ready: () -> Unit
    ) {
        if (stage != Stage.SUBSCRIBE) return
        if (remote && descriptor != null) writeRemote(descriptor)
        else if (subscribed()) ready()
    }

    fun subscribed(): Boolean {
        if (stage != Stage.SUBSCRIBE) return false
        stage = Stage.READY
        return true
    }

    companion object {
        const val BONDED_SETTLE_MS = 1600L
        const val UNBONDED_SETTLE_MS = 300L
        const val BOND_POLL_MS = 200L
        const val MAX_BOND_POLLS = 60
        private const val MAX_SERVICE_CHANGES = 2
        private val TABLE_RETRY_DELAYS = longArrayOf(1500L, 5000L)
    }
}

internal const val REMOTE_CCCD = "remote_cccd"

internal fun remoteSubscription(settings: Map<String, String>) = settings[REMOTE_CCCD] == "true"
