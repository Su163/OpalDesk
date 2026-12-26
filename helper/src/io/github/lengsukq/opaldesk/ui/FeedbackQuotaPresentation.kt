package io.github.lengsukq.opaldesk.ui

import androidx.compose.runtime.Composable
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.diagnostics.FeedbackQuotaSnapshot
import io.github.lengsukq.opaldesk.diagnostics.FeedbackRateLimiter

/** Present the real daily quota in the host's currently selected language. */
@Composable
internal fun feedbackQuotaLimitMessage(quota: FeedbackQuotaSnapshot): String =
    packStringResource(R.string.feedback_quota_limit, quota.maxDaily - quota.remaining, quota.maxDaily)

/** Translate only the known local rate-limit receipt; preserve all other server/error text. */
internal fun isFeedbackQuotaLimitError(error: String, quota: FeedbackQuotaSnapshot): Boolean =
    quota.isExhausted && error == FeedbackRateLimiter.LIMIT_REACHED_MESSAGE
