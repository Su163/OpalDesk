package io.github.lengsukq.opaldesk.external

import org.junit.Assert.*
import org.junit.Test

class PreviewFocusInputGateTest {
    @Test fun queuedDownCannotAcquireNewFocusAuthorizationRetroactively() {
        val workers = mutableListOf<Runnable>()
        val sent = mutableListOf<String>()
        var failure = 0
        var generation = 1L
        var allowed = true
        val q = PreviewInputQueue<Pair<String,Long>>({ workers.add(it) }, { (edge, enqueued) ->
            val decision = PreviewFocusInputGate.decide(enqueued,generation,allowed,false,false)
            if (decision == PreviewFocusInputGate.Decision.SEND) sent.add(edge)
            decision != PreviewFocusInputGate.Decision.REJECT
        },{}, { failure++ })
        q.offer("down" to generation,false)
        generation++
        allowed = false
        allowed = true // Proof of a different focus epoch cannot revive the old DOWN.
        workers.single().run()
        assertTrue(sent.isEmpty())
        assertEquals(1,failure)
    }

    @Test fun pendingProofOnlyAllowsTerminalEdgesAndDropsOldMotionSamples() {
        val gate = PreviewFocusInputGate
        assertEquals(PreviewFocusInputGate.Decision.SEND,gate.decide(1,2,false,true,false))
        assertEquals(PreviewFocusInputGate.Decision.DROP_MOVE,gate.decide(1,2,true,false,true))
        assertEquals(PreviewFocusInputGate.Decision.REJECT,gate.decide(2,2,false,false,false))
        assertEquals(PreviewFocusInputGate.Decision.SEND,gate.decide(2,2,true,false,false))
    }
}
