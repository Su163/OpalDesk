package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.update.AppUpdateHistoryManager
import io.github.lengsukq.opaldesk.update.AppUpdateLogic
import io.github.lengsukq.opaldesk.update.AppUpdateManager
import io.github.lengsukq.opaldesk.update.UpdateHistoryLogic

/**
 * Read-only browser for Stable and Beta Host APKs. The selected browsing channel is local to this
 * dialog state; [AppUpdateManager]'s persisted update channel and reminder are untouched.
 */
@Composable
fun UpdateHistoryModal(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val state by AppUpdateHistoryManager.stateFlow.collectAsState()
    val currentVersion = remember(ctx) { AppUpdateManager.getInstalledVersion(ctx) }
    var expanded by remember { mutableStateOf(emptySet<String>()) }
    var downgradeFor by remember { mutableStateOf<String?>(null) }
    val channel = state.channel
    val feed = state.feed(channel)
    val busy = state.transfer is AppUpdateHistoryManager.Transfer.Downloading ||
        state.transfer is AppUpdateHistoryManager.Transfer.Verifying

    LaunchedEffect(Unit) {
        AppUpdateHistoryManager.open(ctx, AppUpdateManager.getUpdateChannel(ctx))
    }
    LaunchedEffect(channel) { downgradeFor = null }

    OpalPortalDialog(modalKey = "update-history", onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(OpalPalette.ScrimColor)
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                ) { onDismiss() }
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .sizeIn(maxWidth = 600.dp, maxHeight = 720.dp)
                    .fillMaxSize()
                    .liquidGlassSurface(
                        shape = OpalShapes.panel,
                        fill = OpalPalette.LiquidPopoverFill,
                        rim = OpalPalette.LiquidGlassRim,
                        elevation = 22.dp,
                    )
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                    ) {}
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                HistoryHeader(currentVersion = currentVersion, onDismiss = onDismiss)
                HistoryChannelSelector(
                    selected = channel,
                    enabled = !busy,
                    onSelect = { AppUpdateHistoryManager.selectChannel(ctx, it) },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OpalText(
                        text = stringResource(R.string.update_history_browse_note),
                        modifier = Modifier.weight(1f),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = OpalPalette.TextSecondary,
                    )
                    Spacer(Modifier.width(8.dp))
                    OpalButton(
                        label = stringResource(R.string.update_history_refresh),
                        compact = true,
                        filled = false,
                        enabled = !feed.loading && !feed.loadingMore && !busy,
                        onClick = { AppUpdateHistoryManager.refresh(ctx) },
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            AppUpdateManager.openReleaseInBrowser(ctx, channel.releasesUrl)
                        }
                        .padding(vertical = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    OpalText(
                        text = stringResource(R.string.update_history_browser_history),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = OpalPalette.AccentBlue,
                    )
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        feed.error != null && feed.entries.isEmpty() -> HistoryErrorState(
                            message = feed.error.orEmpty(),
                            onRetry = { AppUpdateHistoryManager.retry(ctx) },
                            onBrowser = { AppUpdateManager.openReleaseInBrowser(ctx, channel.releasesUrl) },
                        )
                        feed.entries.isEmpty() && !feed.loaded -> HistoryLoadingState()
                        feed.entries.isEmpty() -> HistoryEmptyState(
                            onRefresh = { AppUpdateHistoryManager.refresh(ctx) },
                            onBrowser = { AppUpdateManager.openReleaseInBrowser(ctx, channel.releasesUrl) },
                        )
                        else -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(bottom = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (feed.error != null) {
                                    item(key = "history-error-banner") {
                                        HistoryErrorBanner(
                                            message = feed.error.orEmpty(),
                                            onRetry = { AppUpdateHistoryManager.retry(ctx) },
                                        )
                                    }
                                }
                                items(feed.entries, key = { it.identity }) { entry ->
                                    val relation = UpdateHistoryLogic.relationToInstalled(
                                        currentVersion,
                                        entry.versionName,
                                    )
                                    HistoryEntryCard(
                                        entry = entry,
                                        currentVersion = currentVersion,
                                        relation = relation,
                                        expanded = entry.identity in expanded,
                                        transfer = state.transfer,
                                        saved = state.saved[entry.identity],
                                        busy = busy,
                                        downgradePrompt = downgradeFor == entry.identity,
                                        onToggleNotes = {
                                            expanded = if (entry.identity in expanded) {
                                                expanded - entry.identity
                                            } else {
                                                expanded + entry.identity
                                            }
                                        },
                                        onRequestDownload = {
                                            if (relation == UpdateHistoryLogic.VersionRelation.OLDER) {
                                                downgradeFor = entry.identity
                                            } else {
                                                AppUpdateHistoryManager.startDownload(ctx, entry)
                                            }
                                        },
                                        onConfirmDowngrade = {
                                            downgradeFor = null
                                            AppUpdateHistoryManager.startDownload(ctx, entry)
                                        },
                                        onCancelDowngrade = { downgradeFor = null },
                                        onRetryDownload = {
                                            AppUpdateHistoryManager.startDownload(ctx, entry)
                                        },
                                        onCancelDownload = { AppUpdateHistoryManager.cancelDownload() },
                                        onBrowser = {
                                            AppUpdateManager.openReleaseInBrowser(ctx, entry.release.htmlUrl)
                                        },
                                        onRefresh = { AppUpdateHistoryManager.refresh(ctx) },
                                        onOpenInstaller = {
                                            state.saved[entry.identity]?.let { saved ->
                                                AppUpdateHistoryManager.openSystemInstaller(ctx, saved)
                                            }
                                        },
                                    )
                                }
                                item(key = "history-footer") {
                                    HistoryListFooter(
                                        loadingMore = feed.loadingMore,
                                        hasMore = feed.hasMore,
                                        onLoadOlder = { AppUpdateHistoryManager.loadOlder(ctx) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryHeader(currentVersion: String, onDismiss: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            OpalText(
                text = stringResource(R.string.update_history_title),
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
            )
            OpalText(
                text = stringResource(R.string.update_history_current, currentVersion),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = OpalPalette.TextSecondary,
            )
        }
        OpalGlyphButton(glyph = ChromeGlyph.CLOSE, size = 30.dp, onClick = onDismiss)
    }
}

@Composable
private fun HistoryChannelSelector(
    selected: AppUpdateLogic.UpdateChannel,
    enabled: Boolean,
    onSelect: (AppUpdateLogic.UpdateChannel) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppUpdateLogic.UpdateChannel.entries.forEach { channel ->
            OpalButton(
                label = stringResource(
                    if (channel == AppUpdateLogic.UpdateChannel.STABLE) R.string.settings_update_stable
                    else R.string.settings_update_beta,
                ),
                compact = true,
                filled = selected == channel,
                enabled = enabled,
                onClick = { onSelect(channel) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun HistoryLoadingState() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        OpalText(
            text = stringResource(R.string.update_history_loading),
            fontSize = 13.sp,
            color = OpalPalette.TextSecondary,
        )
    }
}

@Composable
private fun HistoryEmptyState(onRefresh: () -> Unit, onBrowser: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OpalText(
                text = stringResource(R.string.update_history_empty),
                fontSize = 13.sp,
                color = OpalPalette.TextSecondary,
            )
            OpalText(
                text = stringResource(R.string.update_history_empty_detail),
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = OpalPalette.TextMuted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OpalButton(
                    label = stringResource(R.string.update_history_refresh),
                    compact = true,
                    filled = false,
                    onClick = onRefresh,
                )
                OpalButton(
                    label = stringResource(R.string.update_history_open_browser),
                    compact = true,
                    filled = false,
                    accent = OpalPalette.AccentCyan,
                    onClick = onBrowser,
                )
            }
        }
    }
}

@Composable
private fun HistoryErrorState(message: String, onRetry: () -> Unit, onBrowser: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OpalText(
                text = message,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = OpalPalette.AccentDanger,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OpalButton(
                    label = stringResource(R.string.update_history_retry),
                    compact = true,
                    onClick = onRetry,
                )
                OpalButton(
                    label = stringResource(R.string.update_history_open_browser),
                    compact = true,
                    filled = false,
                    accent = OpalPalette.AccentCyan,
                    onClick = onBrowser,
                )
            }
        }
    }
}

@Composable
private fun HistoryErrorBanner(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(OpalPalette.AccentDanger.copy(alpha = 0.10f))
            .border(0.7.dp, OpalPalette.AccentDanger.copy(alpha = 0.32f), RoundedCornerShape(14.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OpalText(
            text = message,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            color = OpalPalette.AccentDanger,
        )
        OpalButton(
            label = stringResource(R.string.update_history_retry),
            compact = true,
            filled = false,
            onClick = onRetry,
        )
    }
}

@Composable
private fun HistoryListFooter(loadingMore: Boolean, hasMore: Boolean, onLoadOlder: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when {
            loadingMore -> OpalText(
                text = stringResource(R.string.update_history_loading_more),
                fontSize = 12.sp,
                color = OpalPalette.TextSecondary,
            )
            hasMore -> OpalButton(
                label = stringResource(R.string.update_history_load_more),
                compact = true,
                filled = false,
                onClick = onLoadOlder,
            )
            else -> OpalText(
                text = stringResource(R.string.update_history_all_loaded),
                fontSize = 11.5.sp,
                color = OpalPalette.TextMuted,
            )
        }
    }
}
