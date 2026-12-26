package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.diagnostics.FeedbackQuotaSnapshot
import io.github.lengsukq.opaldesk.diagnostics.FeedbackRateLimiter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackQuotaPresentationTest {
    private val exhausted = FeedbackQuotaSnapshot("2026-12-26", 5, 5)
    private val knownMessage = FeedbackRateLimiter.LIMIT_REACHED_MESSAGE

    @Test fun localLimitReceiptIsRecognizedOnlyWhenQuotaIsExhausted() {
        assertTrue(isFeedbackQuotaLimitError(knownMessage, exhausted))
        assertFalse(isFeedbackQuotaLimitError(knownMessage, exhausted.copy(usedToday = 4)))
        assertFalse(isFeedbackQuotaLimitError(knownMessage, exhausted.copy(maxDaily = 7)))
    }

    @Test fun unrelatedErrorsAreNotReplacedEvenWhenQuotaIsExhausted() {
        assertFalse(isFeedbackQuotaLimitError("HTTP 429", exhausted))
        assertFalse(isFeedbackQuotaLimitError("server: $knownMessage", exhausted))
        assertFalse(isFeedbackQuotaLimitError("", exhausted))
    }
}
