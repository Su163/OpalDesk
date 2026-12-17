package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.compositor.AppCatalogRepository
import io.github.lengsukq.opaldesk.input.InputBindingRule

@Composable
internal fun RightClickPassthroughPicker(
    selectedPackages: Set<String>,
    onChange: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val apps by produceState<Map<String, String>?>(null, context) {
        value = AppCatalogRepository.loadLaunchableApps(context)
            .distinctBy { it.pkg }.associate { it.pkg to it.label }
    }
    var query by remember { mutableStateOf("") }
    val rows = remember(apps, selectedPackages, query) {
        val candidates = (apps.orEmpty().keys + selectedPackages).distinct()
        candidates.filter { pkg ->
            pkg.contains(query, ignoreCase = true) || apps?.get(pkg)?.contains(query, ignoreCase = true) == true
        }.sortedWith(compareBy<String> { it !in selectedPackages }.thenBy { apps?.get(it) ?: it })
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OpalText("映射开启时，选中的本机桌面应用不执行返回，右键由应用处理。", fontSize = 11.sp, color = OpalPalette.TextSecondary)
        BasicTextField(
            value = query,
            onValueChange = { query = it.take(100) },
            singleLine = true,
            textStyle = TextStyle(color = OpalPalette.TextPrimary, fontSize = 13.sp),
            modifier = Modifier.fillMaxWidth().background(OpalPalette.ChipFill, RoundedCornerShape(8.dp)),
            decorationBox = { field ->
                Box(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                    if (query.isEmpty()) OpalText("搜索应用名称或包名", fontSize = 12.sp, color = OpalPalette.TextMuted)
                    field()
                }
            },
        )
        if (rows.isEmpty()) {
            OpalText(if (apps == null) "正在加载应用…" else "没有匹配的应用", fontSize = 12.sp, color = OpalPalette.TextMuted)
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                items(rows, key = { it }) { pkg ->
                    val selected = pkg in selectedPackages
                    val canChange = selected || selectedPackages.size < InputBindingRule.MAX_PASSTHROUGH_PACKAGES
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = canChange) {
                                onChange(if (selected) selectedPackages - pkg else selectedPackages + pkg)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            OpalText(apps?.get(pkg) ?: pkg, fontSize = 12.sp)
                            OpalText(pkg, fontSize = 10.sp, color = OpalPalette.TextMuted)
                        }
                        if (selected) OpalText("已选", fontSize = 11.sp, color = OpalPalette.AccentBlue)
                    }
                }
            }
        }
    }
}
