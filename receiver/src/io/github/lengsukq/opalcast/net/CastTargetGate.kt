package io.github.lengsukq.opalcast.net

import java.util.Locale

/** One media target per controller process; catalog/companion roles never
 * acquire a media lease. Keep the lease until the actual socket is closed. */
internal class CastTargetGate {
    private val leases = mutableMapOf<Any, String>()
    private var exclusiveOwner: Any? = null

    @Synchronized
    fun acquire(owner: Any, key: String, exclusive: Boolean = false): Boolean {
        if (key.isBlank() || exclusiveOwner?.let { it != owner } == true || leases.values.any { it != key }) return false
        if (exclusive && leases.keys.any { it != owner }) return false
        if (exclusive) exclusiveOwner = owner
        leases[owner] = key
        return true
    }

    @Synchronized
    fun release(owner: Any) {
        leases.remove(owner)
        if (exclusiveOwner == owner) exclusiveOwner = null
    }

    @Synchronized
    fun hasActiveMedia(): Boolean = leases.isNotEmpty()

    companion object {
        val shared = CastTargetGate()
        fun endpoint(host: String, port: Int): String =
            host.trim().removeSurrounding("[", "]").lowercase(Locale.ROOT) + ":" + port
    }
}
