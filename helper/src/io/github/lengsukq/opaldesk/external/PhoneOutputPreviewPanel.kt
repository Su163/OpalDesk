package io.github.lengsukq.opaldesk.external

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Display
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.ui.*
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource

/** The toolbar is a sibling of the fitted image; tapping it can never touch a remote app. */
@Composable
internal fun PhoneOutputPreviewPanel(
    target: PhonePreviewTarget?, modifier: Modifier, onLeave: () -> Unit,
    leaveLabel: String, expanded: Boolean = false, onToggleExpanded: (() -> Unit)? = null,
) {
    val secured = protectedPreviewWindow()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val foreground = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    val primary = LocalView.current.display?.displayId == Display.DEFAULT_DISPLAY
    var attempt by remember(target) { mutableIntStateOf(0) }
    val eligible = secured && foreground && primary && target != null && target.displayId > 0
    var status by remember(target,attempt,eligible) {
        mutableStateOf(PhonePreviewState(if (eligible) PhonePreviewPhase.CONNECTING else PhonePreviewPhase.UNAVAILABLE))
    }
    Column(modifier.fillMaxWidth(),verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black),
            contentAlignment = Alignment.Center) {
            if (eligible && status.phase != PhonePreviewPhase.UNAVAILABLE) {
                key(target,attempt) {
                    AndroidView(
                        factory = { context -> PhonePreviewTexture(context,target,{ attempt++ }) { status = it } },
                        modifier = Modifier.fillMaxSize(), onRelease = { it.dispose() },update = {},
                    )
                }
            }
            if (status.phase != PhonePreviewPhase.LIVE) {
                Box(Modifier.fillMaxSize().background(Color.Black),contentAlignment = Alignment.Center) {
                    Column(Modifier.padding(horizontal = 20.dp),horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OpalGlyphIcon(ChromeGlyph.EXTERNAL_MONITOR,Color(0xffa9c5e6),28.dp)
                        OpalText(stringResource(if (status.phase == PhonePreviewPhase.CONNECTING)
                            R.string.phone_preview_connecting else R.string.phone_preview_unavailable),
                            color = Color.White,fontSize = 14.sp,fontWeight = FontWeight.SemiBold,textAlign = TextAlign.Center)
                        if (status.phase == PhonePreviewPhase.UNAVAILABLE && eligible)
                            OpalButton(stringResource(R.string.phone_preview_retry),{ attempt++ },compact = true)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val title = status.output?.let { "${it.width} × ${it.height}" } ?: stringResource(R.string.phone_preview_tab)
            Column(Modifier.weight(1f)) {
                OpalText(title,fontSize = 13.sp,fontWeight = FontWeight.SemiBold,maxLines = 1)
                val hint = when {
                    !status.mouseAvailable -> R.string.phone_preview_hint
                    status.outputFocused -> R.string.phone_preview_peripherals_focused
                    else -> R.string.phone_preview_peripherals_select
                }
                if (!expanded) StablePhonePreviewHint(hint)
            }
            if (onToggleExpanded != null)
                OpalButton(stringResource(if (expanded) R.string.phone_preview_collapse else R.string.phone_preview_expand),
                    onToggleExpanded,compact = true,filled = false)
            OpalButton(leaveLabel,onLeave,compact = true,filled = false)
        }
    }
}

/** Reserve the longest actual localized hint at the current width and font scale.
 * The other hints only measure; they are invisible and excluded from accessibility.
 * CONNECTING → LIVE must not resize the texture and reopen its security lease. */
@Composable
private fun StablePhonePreviewHint(selected: Int) {
    val style = TextStyle(fontSize = 11.sp,color = OpalPalette.TextSecondary)
    Box(Modifier.fillMaxWidth()) {
        for (hint in listOf(R.string.phone_preview_hint, R.string.phone_preview_peripherals_select,
                            R.string.phone_preview_peripherals_focused)) {
            val hidden = if (hint == selected) Modifier else Modifier.alpha(0f).clearAndSetSemantics {}
            BasicText(stringResource(hint), modifier = hidden.fillMaxWidth(), style = style)
        }
    }
}

/** Block task snapshots and unrelated phone screen recorders for as long as the preview is present. */
@Composable
private fun protectedPreviewWindow(): Boolean {
    val ctx = LocalContext.current
    val window = remember(ctx) { ctx.previewActivity()?.window }
    var enabled by remember(window) { mutableStateOf(false) }
    DisposableEffect(window) {
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        val already = window != null && (window.attributes.flags and secure) != 0
        if (!already) window?.addFlags(secure)
        enabled = window != null && (window.attributes.flags and secure) != 0
        onDispose { if (!already) window?.clearFlags(secure) }
    }
    return enabled
}

private tailrec fun Context.previewActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext === this) null else baseContext.previewActivity()
    else -> null
}
