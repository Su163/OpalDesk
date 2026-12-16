package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class ExtensionPage { OFFICIAL, COMPONENTS, LANGUAGE, INSTALLED }

@Composable
internal fun ExtensionCenter(
    connected: Boolean,
    isZh: Boolean,
    navController: ConsoleNavigationController? = null,
    onOpenMoonlightLab: (() -> Unit)? = null,
    onOpenWidgets: (() -> Unit)? = null,
) {
    var selected by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(ExtensionPage.OFFICIAL) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OpalText(packText("extensions.title", "Extension Center", "扩展中心", isZh), fontSize = 17.sp)
        OpalSegmentedRow(
            options = listOf(
                packText("extensions.official", "Plugins", "功能插件", isZh),
                packText("extensions.components", "Components", "组件", isZh),
                packText("extensions.languages", "Languages", "语言包", isZh),
                packText("extensions.installed", "Installed", "已安装", isZh),
            ),
            selectedIndex = selected.ordinal,
            onSelect = { selected = ExtensionPage.entries[it] },
            modifier = Modifier.fillMaxWidth(),
        )
        if (selected == ExtensionPage.OFFICIAL || selected == ExtensionPage.INSTALLED) {
            OfficialPluginsSection(connected, isZh, navController, onOpenMoonlightLab,
                installedOnly = selected == ExtensionPage.INSTALLED)
        }
        if (selected != ExtensionPage.OFFICIAL) {
            ResourcePacksSection(selected, isZh, onOpenWidgets)
        }
    }
}
