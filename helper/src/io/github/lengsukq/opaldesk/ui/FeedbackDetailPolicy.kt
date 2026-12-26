package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.diagnostics.FeedbackHistoryLogic
import io.github.lengsukq.opaldesk.diagnostics.FeedbackRecord

internal object FeedbackDetailPolicy {
    fun requestedEventId(scheme: String?, authority: String?, segments: List<String>, packageName: String): String? {
        if (scheme != "feedback" || authority != packageName || segments.size != 1) return null
        return FeedbackHistoryLogic.normalizeEventId(segments.single()).takeIf { it.isNotEmpty() }
    }

    fun ownedReply(records: List<FeedbackRecord>, eventId: String): FeedbackRecord? =
        records.firstOrNull { it.owned && it.eventId == eventId && it.replyNote.isNotBlank() }

    fun canMarkRead(displayed: FeedbackRecord, current: FeedbackRecord?, resumed: Boolean, focused: Boolean,
                    secure: Boolean): Boolean =
        displayed == current && displayed.owned && displayed.replyUnread && displayed.replyNote.isNotBlank() &&
            resumed && focused && secure

    // When space is especially short, a single scrolling card keeps all text and actions reachable.
    fun scrollWholePanel(heightDp: Float, fontScale: Float): Boolean =
        heightDp < 360f || (fontScale >= 1.3f && heightDp < 500f)
}
