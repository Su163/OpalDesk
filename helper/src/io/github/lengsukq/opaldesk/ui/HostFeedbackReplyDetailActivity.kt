package io.github.lengsukq.opaldesk.ui

import android.content.Context
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import io.github.lengsukq.opaldesk.diagnostics.FeedbackInbox
import io.github.lengsukq.opaldesk.diagnostics.FeedbackRecord
import io.github.lengsukq.opaldesk.prefs.OpalLocalePolicy

/**
 * Host renderer behind the original non-exported feedback detail component name.
 * Its secure window exists independently of the console, presentation and notification launcher.
 */
class HostFeedbackReplyDetailActivity : ComponentActivity() {
    private var stopObserving: (() -> Unit)? = null
    private var displayed by mutableStateOf<FeedbackRecord?>(null)
    private var resumed by mutableStateOf(false)
    private var focused by mutableStateOf(false)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(OpalLocalePolicy.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (!isSecure()) return finish()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val data = intent.data
        val id = FeedbackDetailPolicy.requestedEventId(data?.scheme, data?.authority,
            data?.pathSegments.orEmpty(), packageName) ?: return finish()

        setContent {
            OpalTheme {
                ProvideOpalModalPortal(Modifier.fillMaxSize()) {
                    val item = displayed
                    FeedbackReplyDetailModal(item, onDismiss = ::finish)
                    LaunchedEffect(item, resumed, focused) {
                        if (item == null || !FeedbackDetailPolicy.canMarkRead(item, displayed, resumed, focused, isSecure())) {
                            return@LaunchedEffect
                        }
                        // A request/open alone is never a read receipt; wait for a composed frame in a focused secure window.
                        withFrameNanos { }
                        if (!isFinishing && !isDestroyed && window.decorView.isShown &&
                            FeedbackDetailPolicy.canMarkRead(item, displayed, resumed, focused, isSecure())) {
                            FeedbackInbox.markRead(item)
                        }
                    }
                }
            }
        }

        // This callback only runs after the durable inbox has loaded, and never reads content from extras.
        stopObserving = FeedbackInbox.observe { records ->
            if (isFinishing || isDestroyed) return@observe
            val item = FeedbackDetailPolicy.ownedReply(records, id)
            if (item == null) finish() else displayed = item
        }
    }

    private fun isSecure(): Boolean =
        (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0

    override fun onResume() {
        super.onResume()
        resumed = true
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        focused = hasFocus
    }

    override fun onDestroy() {
        stopObserving?.invoke()
        stopObserving = null
        super.onDestroy()
    }
}
