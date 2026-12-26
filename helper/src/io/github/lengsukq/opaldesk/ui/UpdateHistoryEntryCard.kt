package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.update.AppUpdateHistoryManager
import io.github.lengsukq.opaldesk.update.AppUpdateLogic
import io.github.lengsukq.opaldesk.update.UpdateHistoryLogic
import kotlin.math.roundToInt

@Composable
internal fun HistoryEntryCard(
    entry: UpdateHistoryLogic.HistoryEntry,
    currentVersion: String,
    relation: UpdateHistoryLogic.VersionRelation,
    expanded: Boolean,
    transfer: AppUpdateHistoryManager.Transfer,
    saved: AppUpdateHistoryManager.SavedApk?,
    busy: Boolean,
    downgradePrompt: Boolean,
    onToggleNotes: () -> Unit,
    onRequestDownload: () -> Unit,
    onConfirmDowngrade: () -> Unit,
    onCancelDowngrade: () -> Unit,
    onRetryDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onBrowser: () -> Unit,
    onRefresh: () -> Unit,
    onOpenInstaller: () -> Unit,
) {
    val dateLabel = entry.release.publishedDate.ifBlank {
        stringResource(R.string.update_history_date_unknown)
    }
    val sizeLabel = if (entry.release.apkSizeBytes > 0L) {
        AppUpdateLogic.formatByteSize(entry.release.apkSizeBytes)
    } else {
        stringResource(R.string.update_history_size_unknown)
    }
    val channelLabel = stringResource(
        if (entry.channel == AppUpdateLogic.UpdateChannel.STABLE) R.string.settings_update_stable
        else R.string.settings_update_beta,
    )
    val channelColor = if (entry.channel == AppUpdateLogic.UpdateChannel.STABLE) {
        OpalPalette.AccentCyan
    } else {
        OpalPalette.AccentAmber
    }
    val relationLabel = stringResource(
        when (relation) {
            UpdateHistoryLogic.VersionRelation.CURRENT -> R.string.update_history_badge_current
            UpdateHistoryLogic.VersionRelation.NEWER -> R.string.update_history_badge_newer
            UpdateHistoryLogic.VersionRelation.OLDER -> R.string.update_history_badge_older
        },
    )
    val relationColor = when (relation) {
        UpdateHistoryLogic.VersionRelation.CURRENT -> OpalPalette.AccentEmerald
        UpdateHistoryLogic.VersionRelation.NEWER -> OpalPalette.AccentBlue
        UpdateHistoryLogic.VersionRelation.OLDER -> OpalPalette.AccentAmber
    }
    val activeDownload = (transfer as? AppUpdateHistoryManager.Transfer.Downloading)
        ?.takeIf { it.identity == entry.identity }
    val verifying = (transfer as? AppUpdateHistoryManager.Transfer.Verifying)
        ?.takeIf { it.identity == entry.identity }
    val failed = (transfer as? AppUpdateHistoryManager.Transfer.Failed)
        ?.takeIf { it.identity == entry.identity }
    val missingDigest = !UpdateHistoryLogic.hasTrustedDigest(entry)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(OpalPalette.ChipFill)
            .border(0.75.dp, OpalPalette.BorderHairline, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        OpalText(
            text = entry.tagName,
            fontSize = 14.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OpalStatusBadge(label = relationLabel, color = relationColor)
            OpalStatusBadge(label = channelLabel, color = channelColor)
        }
        OpalText(
            text = stringResource(
                R.string.update_history_meta,
                entry.versionName,
                dateLabel,
                sizeLabel,
            ),
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontFamily = FontFamily.Monospace,
            color = OpalPalette.TextSecondary,
        )
        if (relation == UpdateHistoryLogic.VersionRelation.OLDER) {
            OpalText(
                text = stringResource(R.string.update_history_downgrade_warning),
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = OpalPalette.AccentAmber,
            )
        }
        if (expanded) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(OpalPalette.ChipActiveFill)
                    .border(0.7.dp, OpalPalette.BorderHairline, RoundedCornerShape(12.dp))
                    .desktopVerticalScroll(rememberScrollState())
                    .padding(10.dp),
            ) {
                OpalText(
                    text = entry.release.body,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = OpalPalette.TextPrimary,
                )
            }
        }
        OpalButton(
            label = stringResource(
                if (expanded) R.string.update_history_hide_notes else R.string.update_history_show_notes,
            ),
            compact = true,
            filled = false,
            accent = OpalPalette.TextSecondary,
            onClick = onToggleNotes,
            modifier = Modifier.fillMaxWidth(),
        )
        when {
            activeDownload != null -> HistoryDownloadProgress(activeDownload, onCancelDownload)
            verifying != null -> OpalText(
                text = stringResource(R.string.update_history_verifying),
                fontSize = 12.sp,
                color = OpalPalette.AccentBlue,
            )
            failed != null -> HistoryDownloadFailed(
                message = failed.message,
                onRetry = onRetryDownload,
                onBrowser = onBrowser,
            )
            saved != null -> HistorySaved(
                saved = saved,
                onOpenInstaller = onOpenInstaller,
                onBrowser = onBrowser,
            )
            missingDigest -> HistoryMissingDigest(
                busy = busy,
                onRefresh = onRefresh,
                onBrowser = onBrowser,
            )
            downgradePrompt && !busy -> HistoryDowngradePrompt(
                currentVersion = currentVersion,
                onConfirm = onConfirmDowngrade,
                onCancel = onCancelDowngrade,
            )
            else -> Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OpalButton(
                    label = stringResource(R.string.update_history_download_apk),
                    compact = true,
                    enabled = !busy,
                    onClick = onRequestDownload,
                    modifier = Modifier.weight(1f),
                )
                OpalButton(
                    label = stringResource(R.string.update_history_browser_download),
                    compact = true,
                    filled = false,
                    accent = OpalPalette.AccentCyan,
                    onClick = onBrowser,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun HistoryDownloadProgress(
    transfer: AppUpdateHistoryManager.Transfer.Downloading,
    onCancel: () -> Unit,
) {
    val fraction = if (transfer.totalBytes > 0L) {
        (transfer.downloadedBytes.toFloat() / transfer.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val pct = (fraction * 100f).roundToInt()
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OpalText(
                text = stringResource(R.string.update_history_downloading),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = OpalPalette.TextSecondary,
            )
            OpalText(
                text = if (transfer.totalBytes > 0L) {
                    stringResource(
                        R.string.update_history_progress,
                        AppUpdateLogic.formatByteSize(transfer.downloadedBytes),
                        AppUpdateLogic.formatByteSize(transfer.totalBytes),
                        pct,
                    )
                } else {
                    AppUpdateLogic.formatByteSize(transfer.downloadedBytes)
                },
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = OpalPalette.AccentBlue,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(CircleShape)
                .background(OpalPalette.ChipFill)
                .border(0.6.dp, OpalPalette.BorderHairline, CircleShape),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(
                        if (transfer.totalBytes > 0L) fraction.coerceAtLeast(0.03f) else 0.35f,
                    )
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(OpalPalette.AccentBlue),
            )
        }
        OpalButton(
            label = stringResource(R.string.update_history_cancel_download),
            compact = true,
            filled = false,
            accent = OpalPalette.AccentDanger,
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun HistoryDownloadFailed(message: String, onRetry: () -> Unit, onBrowser: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OpalText(
            text = message,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = OpalPalette.AccentDanger,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OpalButton(
                label = stringResource(R.string.update_history_retry),
                compact = true,
                onClick = onRetry,
                modifier = Modifier.weight(1f),
            )
            OpalButton(
                label = stringResource(R.string.update_history_browser_download),
                compact = true,
                filled = false,
                accent = OpalPalette.AccentCyan,
                onClick = onBrowser,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
internal fun HistorySaved(
    saved: AppUpdateHistoryManager.SavedApk,
    onOpenInstaller: () -> Unit,
    onBrowser: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OpalText(
            text = stringResource(R.string.update_history_saved, saved.displayName),
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            color = OpalPalette.AccentEmerald,
            fontWeight = FontWeight.Medium,
        )
        OpalText(
            text = stringResource(R.string.update_history_saved_hint),
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = OpalPalette.TextSecondary,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OpalButton(
                label = stringResource(R.string.update_history_open_installer),
                compact = true,
                accent = OpalPalette.AccentEmerald,
                onClick = onOpenInstaller,
                modifier = Modifier.weight(1.2f),
            )
            OpalButton(
                label = stringResource(R.string.update_history_browser_download),
                compact = true,
                filled = false,
                accent = OpalPalette.AccentCyan,
                onClick = onBrowser,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
internal fun HistoryMissingDigest(busy: Boolean, onRefresh: () -> Unit, onBrowser: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OpalText(
            text = stringResource(R.string.update_history_missing_digest),
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = OpalPalette.AccentDanger,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OpalButton(
                label = stringResource(R.string.update_history_refresh),
                compact = true,
                filled = false,
                enabled = !busy,
                onClick = onRefresh,
                modifier = Modifier.weight(1f),
            )
            OpalButton(
                label = stringResource(R.string.update_history_browser_download),
                compact = true,
                filled = false,
                accent = OpalPalette.AccentCyan,
                onClick = onBrowser,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
internal fun HistoryDowngradePrompt(
    currentVersion: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(OpalPalette.AccentAmber.copy(alpha = 0.10f))
            .border(0.7.dp, OpalPalette.AccentAmber.copy(alpha = 0.34f), RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OpalText(
            text = stringResource(R.string.update_history_downgrade_prompt, currentVersion),
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
            color = OpalPalette.AccentAmber,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OpalButton(
                label = stringResource(R.string.update_history_cancel),
                compact = true,
                filled = false,
                onClick = onCancel,
                modifier = Modifier.weight(1f),
            )
            OpalButton(
                label = stringResource(R.string.update_history_continue_download),
                compact = true,
                accent = OpalPalette.AccentAmber,
                onClick = onConfirm,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
