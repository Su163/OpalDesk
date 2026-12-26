package io.github.lengsukq.opaldesk.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FeedbackReportNoticePolicyTest {
    @Test fun newReportCanReachExplicitVersionWarningAfterPreviousSuccess() {
        assertEquals(FeedbackVersionNotice.HIDDEN,
            FeedbackReportNoticePolicy.versionNotice(false, true, false, true))
        assertEquals(FeedbackVersionNotice.CONFIRMATION,
            FeedbackReportNoticePolicy.versionNotice(false, true, true, true))
    }

    @Test fun firstReportShowsOptionalWarningUntilConfirmationIsRequested() {
        assertEquals(FeedbackVersionNotice.OPTIONAL,
            FeedbackReportNoticePolicy.versionNotice(false, true, false, false))
        assertEquals(FeedbackVersionNotice.CONFIRMATION,
            FeedbackReportNoticePolicy.versionNotice(false, true, true, false))
    }

    @Test fun neverShowsBugVersionWarningForFeatureOrUnknownUpdate() {
        assertEquals(FeedbackVersionNotice.HIDDEN,
            FeedbackReportNoticePolicy.versionNotice(true, true, true, true))
        assertEquals(FeedbackVersionNotice.HIDDEN,
            FeedbackReportNoticePolicy.versionNotice(false, false, true, false))
    }
}
