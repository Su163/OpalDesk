package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.cast.CastPeerAddressBook
import io.github.lengsukq.opaldesk.cast.CastPrivateRangeDiscovery
import io.github.lengsukq.opaldesk.cast.PrivateCastRange
import kotlinx.coroutines.CancellationException
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource

@Composable
internal fun ManualCastAddressOptions(
    book: CastPeerAddressBook,
    recent: List<String>,
    lockedOut: Boolean,
    onChoose: (String) -> Unit,
    onClear: () -> Unit,
) {
    if (recent.isNotEmpty()) {
        OpalText(stringResource(R.string.cast_manual_recent), fontSize = 12.sp, color = OpalPalette.TextSecondary)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            recent.forEach { address ->
                OpalButton(label = address, filled = false, compact = true, onClick = { onChoose(address) })
            }
            OpalButton(label = stringResource(R.string.cast_manual_clear), compact = true, filled = false, onClick = onClear)
        }
    }
    var expanded by remember { mutableStateOf(false) }
    OpalButton(
        label = stringResource(if (expanded) R.string.cast_manual_range_hide else R.string.cast_manual_range_show),
        compact = true, filled = false, onClick = { expanded = !expanded },
    )
    if (expanded) RangeScanControls(book, lockedOut, onChoose)
}

@Composable
private fun RangeScanControls(book: CastPeerAddressBook, lockedOut: Boolean, onChoose: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    val foreground = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    var input by remember(book) { mutableStateOf(book.range()) }
    val parsed = remember(input) { PrivateCastRange.parse(input) }
    var request by remember { mutableStateOf<CastPrivateRangeDiscovery?>(null) }
    var result by remember { mutableStateOf<CastPrivateRangeDiscovery.Result?>(null) }
    fun cancel() { request?.close(); request = null }
    val active = request
    DisposableEffect(active) { onDispose { active?.close() } }
    LaunchedEffect(active, lockedOut, foreground) {
        if (active == null) return@LaunchedEffect
        if (lockedOut || !foreground) { cancel(); return@LaunchedEffect }
        val range = parsed ?: return@LaunchedEffect
        try {
            val found = active.discover(context, range)
            if (request === active) result = found
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            if (request === active) result = CastPrivateRangeDiscovery.Result(emptyList(), false, false)
        } finally {
            active.close()
            if (request === active) request = null
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OpalText(stringResource(R.string.cast_manual_range_hint), fontSize = 12.sp, color = OpalPalette.TextSecondary)
        OpalTextInput(input, {
            if (it.length <= 48) { input = it; result = null; if (it.isBlank()) book.setRange("") }
        }, stringResource(R.string.cast_manual_range_placeholder), Modifier.fillMaxWidth(), enabled = active == null)
        if (input.isNotEmpty() && parsed == null) {
            OpalText(stringResource(R.string.cast_manual_range_invalid), fontSize = 12.sp, color = OpalPalette.AccentDanger)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OpalButton(
                label = stringResource(if (active == null) R.string.cast_manual_range_find else R.string.cast_manual_range_cancel),
                compact = true, enabled = active != null || (parsed != null && foreground && !lockedOut),
                onClick = {
                    if (active != null) cancel() else {
                        book.setRange(input)
                        result = null
                        request = CastPrivateRangeDiscovery()
                    }
                },
            )
            if (input.isNotEmpty() && active == null) OpalButton(
                label = stringResource(R.string.cast_manual_range_forget), compact = true, filled = false,
                onClick = { book.setRange(""); input = ""; result = null },
            )
        }
        result?.let { found ->
            val message = when {
                !found.networkAvailable -> R.string.cast_manual_range_network
                !found.complete -> R.string.cast_manual_range_partial
                found.candidates.isEmpty() -> R.string.cast_manual_range_empty
                else -> R.string.cast_manual_range_choose
            }
            OpalText(stringResource(message), fontSize = 12.sp, color = OpalPalette.TextSecondary)
            found.candidates.forEach { peer ->
                val endpoint = "${peer.host}:${peer.port}"
                OpalButton(label = peer.name + " · " + endpoint, compact = true, filled = false, onClick = { onChoose(endpoint) })
            }
        }
    }
}
