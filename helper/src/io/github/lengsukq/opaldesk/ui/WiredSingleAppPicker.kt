package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeService
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.compositor.AppCatalogRepository
import io.github.lengsukq.opaldesk.compositor.InstalledAppEntry

@Composable
internal fun WiredSingleAppPicker(display: BridgeService.ExternalDisplayInfo, dismiss: () -> Unit) {
    val ctx = LocalContext.current
    val apps by produceState<List<InstalledAppEntry>?>(null, ctx, display.displayId) {
        value = AppCatalogRepository.loadLaunchableApps(ctx).filter {
            it.pkg != ctx.packageName && it.activityClass.isNotBlank() && it.userId >= 0
        }
    }
    val choices = apps.orEmpty()
    OpalPortalDialog(modalKey = "wired-single-app-${display.displayId}", onDismissRequest = dismiss) {
        Box(Modifier.fillMaxSize().padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            UnifiedAppLauncherPanel(
                choices.map { app ->
                    UnifiedAppItem(app.pkg, app.activityClass, app.label,
                        userId = app.userId, profileType = app.profileType)
                },
                searchPlaceholder = packStringResource(R.string.display_single_app_search),
                onSelectApp = { selected ->
                    choices.firstOrNull { it.pkg == selected.pkg && it.userId == selected.userId &&
                        it.activityClass == selected.activityClass }?.let { app ->
                        dismiss()
                        BridgeService.projectToDisplay(ctx, display.displayId, display.transport,
                            isPresentationCapable = display.isPresentationCapable, singleApp = app)
                    }
                },
                statusText = if (apps == null) packStringResource(R.string.display_single_app_loading_catalog) else "",
                headerContent = {
                    OpalText(packStringResource(R.string.display_single_app_picker_title), fontSize = 18.sp)
                    OpalText(display.name, color = OpalPalette.TextMuted, fontSize = 12.sp)
                },
                topControlsContent = {
                    OpalButton(packStringResource(R.string.common_cancel), dismiss, compact = true, filled = false)
                },
            )
        }
    }
}
