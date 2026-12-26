package io.github.lengsukq.opaldesk.external

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Display
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.OpalLocalePolicy
import io.github.lengsukq.opaldesk.service.DisplayLaunchHelper
import io.github.lengsukq.opaldesk.ui.OpalTheme
import io.github.lengsukq.opaldesk.ui.packStringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Single app casting has no desktop/relative pointer owner. Offer only its own confirmed output. */
internal class StandalonePhonePreviewActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(OpalLocalePolicy.wrapContext(base))

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        io.github.lengsukq.opaldesk.prefs.AppPrefs.hydrateFlows(applicationContext)
        val expected = intent.getStringExtra(EXPECTED) ?: run { finish(); return }
        if (display?.displayId != Display.DEFAULT_DISPLAY || !matches(expected)) { finish(); return }
        setContent {
            OpalTheme {
                val remote by BridgeClient.remoteStatusFlow.collectAsState()
                val valid = !remote.hasActiveDesktopCast && remote.activeStandalonePackages.singleOrNull() == expected
                var source by remember { mutableStateOf<PhonePreviewTarget?>(null) }
                var checked by remember { mutableStateOf(false) }
                LaunchedEffect(valid) {
                    if (!valid) { finish(); return@LaunchedEffect }
                    source = withContext(Dispatchers.IO) { PhoneOutputPreviewPort.soleStandalone(expected) }
                        ?.takeIf { matches(expected) }
                    checked = true
                }
                if (checked) PhoneOutputPreviewPanel(
                    source.takeIf { valid },
                    Modifier.fillMaxSize().systemBarsPadding().padding(10.dp),
                    onLeave = ::finish,leaveLabel = packStringResource(R.string.phone_preview_back),
                )
            }
        }
    }

    companion object {
        private const val EXPECTED = "active_standalone_package"

        fun open(ctx: Context, app: String) {
            if (!matches(app) || !DisplayLaunchHelper.launchOnDisplay0(ctx,
                    Intent(ctx,StandalonePhonePreviewActivity::class.java).putExtra(EXPECTED,app))) {
                Toast.makeText(ctx,R.string.phone_preview_unavailable_notice,Toast.LENGTH_SHORT).show()
            }
        }

        private fun matches(app: String): Boolean {
            val remote = BridgeClient.remoteStatusFlow.value
            return app.isNotBlank() && !remote.hasActiveDesktopCast &&
                remote.activeStandalonePackages.singleOrNull() == app
        }
    }
}
