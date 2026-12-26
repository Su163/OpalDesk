package io.github.lengsukq.opaldesk.input

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompositePointerReplayGuardTest {
    private fun key(eventTime: Long) = CompositePointerReplayKey(
        kind = 2, action = 0, source = 0x01000010, deviceId = 3, eventTime = eventTime,
        downTime = eventTime, metaState = 0, keyCode = 96, repeatCount = 0, scanCode = 304,
        x = 0f, y = 0f, buttonState = 0, actionButton = 0, pointerCount = 0, toolType = 0, axisHash = 0,
    )

    @Test fun replayIsConsumedExactlyOnce() {
        val guard = CompositePointerReplayGuard(ttlNanos = 100)
        val copy = key(42)
        guard.record(copy, 10)
        assertTrue(guard.consumeIfReplay(copy, 20))
        assertFalse(guard.consumeIfReplay(copy, 21))
    }

    @Test fun staleReplayIsBoundedByTime() {
        val guard = CompositePointerReplayGuard(ttlNanos = 100)
        guard.record(key(42), 10)
        assertFalse(guard.consumeIfReplay(key(42), 111))
    }

    @Test fun oldestReplayIsEvictedAtCapacity() {
        val guard = CompositePointerReplayGuard(capacity = 2, ttlNanos = 1000)
        guard.record(key(1), 10)
        guard.record(key(2), 11)
        guard.record(key(3), 12)
        assertFalse(guard.consumeIfReplay(key(1), 13))
        assertTrue(guard.consumeIfReplay(key(2), 13))
        assertTrue(guard.consumeIfReplay(key(3), 13))
    }
}
