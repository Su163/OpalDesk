package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.diagnostics.FeedbackRecord
import org.junit.Assert.*
import org.junit.Test

class FeedbackDetailPolicyTest {
    private val eventId = "0123456789abcdef0123456789abcdef"
    private val packageName = "io.github.lengsukq.opaldesk"
    private fun reply() = FeedbackRecord(eventId, "01234567", "local report", "1.0.46", 1L,
        replyNote = "maintainer reply", replyId = "reply-1", replyUnread = true)

    @Test fun oldExplicitInboxAndNotificationUriRemainsValid() {
        assertEquals(eventId, FeedbackDetailPolicy.requestedEventId("feedback", packageName, listOf(eventId), packageName))
        assertEquals(eventId, FeedbackDetailPolicy.requestedEventId("feedback", packageName, listOf(eventId.uppercase()), packageName))
    }

    @Test fun rejectsForeignMalformedOrExtraPathRequests() {
        assertNull(FeedbackDetailPolicy.requestedEventId("https", packageName, listOf(eventId), packageName))
        assertNull(FeedbackDetailPolicy.requestedEventId("feedback", "other.app", listOf(eventId), packageName))
        assertNull(FeedbackDetailPolicy.requestedEventId("feedback", packageName, listOf("x", eventId), packageName))
        assertNull(FeedbackDetailPolicy.requestedEventId("feedback", packageName, listOf("invalid"), packageName))
        assertNull(FeedbackDetailPolicy.requestedEventId("feedback", packageName, emptyList(), packageName))
    }

    @Test fun detailRequiresTheExactLocallyOwnedReply() {
        val reply = reply()
        assertEquals(reply, FeedbackDetailPolicy.ownedReply(listOf(reply), eventId))
        assertNull(FeedbackDetailPolicy.ownedReply(listOf(reply.copy(fromCodeLookup = true)), eventId))
        assertNull(FeedbackDetailPolicy.ownedReply(listOf(reply.copy(replyNote = "")), eventId))
        assertNull(FeedbackDetailPolicy.ownedReply(listOf(reply.copy(eventId = "f".repeat(32))), eventId))
    }

    @Test fun readReceiptRequiresTheDisplayedRevisionAndSecureFocusedResumedWindow() {
        val reply = reply()
        assertTrue(FeedbackDetailPolicy.canMarkRead(reply, reply, true, true, true))
        assertFalse(FeedbackDetailPolicy.canMarkRead(reply, reply, false, true, true))
        assertFalse(FeedbackDetailPolicy.canMarkRead(reply, reply, true, false, true))
        assertFalse(FeedbackDetailPolicy.canMarkRead(reply, reply, true, true, false))
        assertFalse(FeedbackDetailPolicy.canMarkRead(reply, reply.copy(replyId = "reply-2"), true, true, true))
        assertFalse(FeedbackDetailPolicy.canMarkRead(reply, reply.copy(replyNote = "edited"), true, true, true))
        assertFalse(FeedbackDetailPolicy.canMarkRead(reply.copy(replyUnread = false), reply, true, true, true))
        assertFalse(FeedbackDetailPolicy.canMarkRead(reply, null, true, true, true))
    }

    @Test fun shortLandscapeAndLargeTextKeepAllActionsInScrollReach() {
        assertTrue(FeedbackDetailPolicy.scrollWholePanel(240f, 1f))
        assertTrue(FeedbackDetailPolicy.scrollWholePanel(400f, 1.3f))
        assertFalse(FeedbackDetailPolicy.scrollWholePanel(640f, 1.3f))
        assertFalse(FeedbackDetailPolicy.scrollWholePanel(600f, 1f))
    }
}
