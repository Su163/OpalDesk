package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.compositor.AppCatalogRepository
import io.github.lengsukq.opaldesk.compositor.InstalledAppEntry
import io.github.lengsukq.opaldesk.input.DesktopShortcutApp

@Composable
internal fun DesktopShortcutAppPicker(isZh: Boolean, onSelect: (String) -> Unit) {
    val context = LocalContext.current
    val apps by produceState<List<InstalledAppEntry>?>(null, context) {
        value = AppCatalogRepository.loadLaunchableApps(context)
            .filter { it.userId == 0 && it.pkg != context.packageName && DesktopShortcutApp.parse(it.pkg) != null }
            .distinctBy { it.pkg }
    }
    var query by remember { mutableStateOf("") }
    val searchHint = if (isZh) "搜索本机应用" else "Search local apps"
    val choices = remember(apps, query) { apps.orEmpty().filter {
        it.label.contains(query, ignoreCase = true) || it.pkg.contains(query, ignoreCase = true)
    } }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicTextField(query, { query = it.take(100) }, singleLine = true,
            textStyle = TextStyle(color = OpalPalette.TextPrimary, fontSize = 14.sp),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { field ->
                if (query.isEmpty()) OpalText(searchHint, color = OpalPalette.TextMuted)
                field()
            })
        when {
            apps == null -> OpalText(if (isZh) "正在加载应用…" else "Loading apps…", fontSize = 12.sp)
            choices.isEmpty() -> OpalText(if (isZh) "没有匹配的应用" else "No matching apps", fontSize = 12.sp)
            else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 192.dp)) {
                items(choices, key = { it.pkg }) { app ->
                    OpalButton(app.label, { onSelect(app.pkg) }, modifier = Modifier.fillMaxWidth(), filled = false, compact = true)
                }
            }
        }
    }
}
