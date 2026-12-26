package io.github.lengsukq.opaldesk.ui

internal enum class FeedbackVersionNotice { HIDDEN, OPTIONAL, CONFIRMATION }

/** Footer and report body must agree about whether explicit version confirmation is reachable. */
internal object FeedbackReportNoticePolicy {
    fun versionNotice(
        isFeature: Boolean,
        hasKnownUpdate: Boolean,
        confirmationRequested: Boolean,
        lastUploadSucceeded: Boolean,
    ): FeedbackVersionNotice = when {
        isFeature || !hasKnownUpdate -> FeedbackVersionNotice.HIDDEN
        // A previous successful receipt must not suppress confirmation for a new report.
        confirmationRequested -> FeedbackVersionNotice.CONFIRMATION
        lastUploadSucceeded -> FeedbackVersionNotice.HIDDEN
        else -> FeedbackVersionNotice.OPTIONAL
    }
}
