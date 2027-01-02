package io.github.lengsukq.opaldesk.extensions.iccoa

/** Calibration may consume a full gesture. Never forward its tail or synthesize an UP. */
internal class CarlinkProjectedTouchGate(
    private val map: (CarTouch) -> CarTouch?,
    private val send: (CarTouch) -> Unit,
    private val sendCancel: () -> Unit,
) {
    private var emitted = false
    private var swallowed = false
    private var previous: CarTouch? = null

    @Synchronized fun cancel() {
        previous?.let { map(it.copy(action=3,index=0)) }
        previous = null
        if (emitted) sendCancel()
        emitted = false
        swallowed = false
    }

    @Synchronized fun apply(event: CarTouch) {
        if (event.action == 0) {
            if (emitted || previous != null) cancel()
            swallowed = false
        }
        val ended = event.action == 1 || event.action == 3
        previous = event.takeUnless { ended }
        val mapped = map(event)
        if (mapped == null || swallowed) {
            if (emitted) sendCancel()
            emitted = false
            swallowed = !ended
            return
        }
        if (mapped.action != 0 && !emitted) return
        send(mapped)
        emitted = !ended
    }
}
