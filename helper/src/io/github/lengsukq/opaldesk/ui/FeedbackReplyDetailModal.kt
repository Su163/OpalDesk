package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.diagnostics.FeedbackKind
import io.github.lengsukq.opaldesk.diagnostics.FeedbackRecord
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource

/** The same detail popup for the home banner, history and notifications. */
@Composable
internal fun FeedbackReplyDetailModal(record: FeedbackRecord?, onDismiss: () -> Unit) {
    FeedbackGlassPanel(
        modalKey = "feedback-reply-detail",
        paneTitle = stringResource(R.string.feedback_detail_title),
        dismissible = true,
        onDismissRequest = onDismiss,
        header = {
            OpalText(stringResource(R.string.feedback_detail_title), fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() })
            if (record != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    SelectionContainer(Modifier.weight(1f)) {
                        OpalText("#${record.shortCode}", fontFamily = FontFamily.Monospace,
                            fontSize = 14.sp, color = OpalPalette.TextSecondary)
                    }
                    val isFeature = record.kind == FeedbackKind.FEATURE
                    OpalStatusBadge(stringResource(if (isFeature) R.string.feedback_kind_feature else R.string.feedback_kind_bug),
                        if (isFeature) OpalPalette.AccentCyan else OpalPalette.AccentBlue)
                }
            }
        },
        actions = {
            OpalButton(stringResource(R.string.common_done), onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { role = Role.Button })
        },
    ) {
        if (record == null) {
            OpalText(stringResource(R.string.feedback_detail_loading), color = OpalPalette.TextSecondary, fontSize = 14.sp)
        } else {
            ReplyDetailSection(stringResource(R.string.feedback_detail_original)) {
                SelectionContainer {
                    OpalText(record.summary, fontSize = 15.sp, lineHeight = 22.sp)
                }
            }
            if (record.fixedVersion.isNotBlank()) {
                SelectionContainer {
                    OpalText(stringResource(R.string.feedback_detail_fixed, record.fixedVersion),
                        color = OpalPalette.TextSecondary, fontSize = 13.sp, lineHeight = 19.sp)
                }
            }
            ReplyDetailSection(stringResource(R.string.feedback_detail_reply)) {
                // Uses the very same allowed-URL, selectable text and long-press safety path as history.
                DeveloperReplyText(record.replyNote, includeLabel = false)
            }
        }
    }
}

@Composable
private fun ReplyDetailSection(label: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(OpalShapes.compact).background(OpalPalette.ChipFill)
            .border(0.7.dp, OpalPalette.BorderHairline, OpalShapes.compact).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OpalText(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            color = OpalPalette.TextSecondary, modifier = Modifier.semantics { heading() })
        content()
    }
}
