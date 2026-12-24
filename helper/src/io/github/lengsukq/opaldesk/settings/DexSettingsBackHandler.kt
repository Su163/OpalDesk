package io.github.lengsukq.opaldesk.settings

import android.view.KeyEvent
import android.view.Window
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.compositor.WorkspaceUiState

/** When a settings caption menu is open, let its existing BackHandler consume Back once.
 * An activity must not also dismiss the menu on raw key-down before Android delivers system Back.
 * The marker belongs to this window, never to the process or another display.
 */
@Composable
internal fun DexSettingsBackHandler(ui: WorkspaceUiState, onBack: () -> Unit) {
    if (!ui.dexSettingsFocused || LocalOnBackPressedDispatcherOwner.current == null) return
    BackHandler(onBack = onBack)
    val root = LocalView.current.rootView
    val settingsMenuOpen = ui.windowHeaderMenu?.let { it.windowId == null } == true
    if (settingsMenuOpen) DisposableEffect(root) {
        val owner = Any()
        root.setTag(R.id.dex_settings_owns_caption_back, owner)
        onDispose {
            if (root.getTag(R.id.dex_settings_owns_caption_back) === owner)
                root.setTag(R.id.dex_settings_owns_caption_back, null)
        }
    }
}

internal fun Window.settingsCaptionOwnsBack(event: KeyEvent): Boolean =
    event.keyCode == KeyEvent.KEYCODE_BACK && decorView.rootView.getTag(R.id.dex_settings_owns_caption_back) != null
