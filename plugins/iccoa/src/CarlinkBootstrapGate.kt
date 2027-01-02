package io.github.lengsukq.opaldesk.extensions.iccoa

import java.util.concurrent.atomic.AtomicReference

/** A service-table change must never make a submitted PIN reusable or duplicate a network request. */
internal class CarlinkBootstrapGate {
    private enum class Stage { WAITING, SUBMITTED, OFFER, INVALIDATED }
    enum class OnChange { REBUILD, STOP, NETWORK_OWNED }
    private val stage = AtomicReference(Stage.WAITING)
    fun submitted() = stage.get() != Stage.WAITING
    fun received() = stage.get() == Stage.OFFER
    fun submit(): Boolean = stage.compareAndSet(Stage.WAITING, Stage.SUBMITTED)
    fun acceptOffer(): Boolean = stage.compareAndSet(Stage.SUBMITTED, Stage.OFFER)
    fun changed(): OnChange {
        while (true) {
            when (stage.get()) {
                Stage.WAITING -> return OnChange.REBUILD
                Stage.SUBMITTED -> if (stage.compareAndSet(Stage.SUBMITTED, Stage.INVALIDATED)) return OnChange.STOP
                Stage.INVALIDATED -> return OnChange.STOP
                Stage.OFFER -> return OnChange.NETWORK_OWNED
            }
        }
    }
}
