package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.OpalShapes
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import io.github.lengsukq.opaldesk.ui.desktopMotionClick
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.OpalGlyphButton
import io.github.lengsukq.opaldesk.ui.OpalGlyphIcon
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.OpalTextInput
import io.github.lengsukq.opaldesk.ui.settingSearchHighlight

@Composable
internal fun DexSettingResultList(results: List<SettingId>, isZh: Boolean, onSelect: (SettingId) -> Unit) {
    if (results.isEmpty()) return
    OpalText(text = if (isZh) "设置项" else "Matching settings", color = OpalPalette.TextMuted, fontSize = 11.sp, modifier = Modifier.padding(6.dp))
    results.forEach { result ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(OpalPalette.GlassSurface)
            .desktopMotionClick { onSelect(result) }.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                OpalText(text = result.title(isZh), fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 2)
                OpalText(text = result.category.meta().title(isZh), fontSize = 10.sp, color = OpalPalette.TextMuted, maxLines = 1)
            }
            OpalText(text = "›", color = OpalPalette.AccentBlue, fontSize = 15.sp)
        }
    }
    Spacer(Modifier.height(6.dp))
    DexSettingsDivider()
}

@Composable
internal fun DexSettingsGroupCard(
    title: String,
    subtitle: String = "",
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(12.dp),
    settingId: SettingId? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = OpalShapes.card
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(OpalPalette.GlassSurface)
            .border(0.65.dp, OpalPalette.BorderHairline, shape)
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OpalText(text = title, modifier = Modifier.settingSearchHighlight(settingId), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle.isNotEmpty()) {
                OpalText(text = subtitle, fontSize = 12.sp, color = OpalPalette.TextSecondary)
            }
        }
        content()
    }
}

@Composable
internal fun DexSettingsDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(0.75.dp)
            .background(OpalPalette.DividerColor),
    )
}

@Composable
internal fun DexSettingsCategoryIconBadge(
    glyph: ChromeGlyph,
    accent: Color,
    size: Dp = 28.dp,
) {
    val shape = RoundedCornerShape(size * 0.30f)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(accent.copy(alpha = if (OpalPalette.isDark) 0.85f else 0.92f))
            .border(0.6.dp, Color.White.copy(alpha = 0.30f), shape),
        contentAlignment = Alignment.Center,
    ) {
        OpalGlyphIcon(glyph = glyph, tint = Color.White, size = size * 0.54f)
    }
}

@Composable
internal fun DexSettingsActionRow(
    title: String,
    subtitle: String,
    actionLabel: String,
    accent: Color = OpalPalette.AccentBlue,
    filled: Boolean = false,
    settingId: SettingId? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            OpalText(text = title, modifier = Modifier.settingSearchHighlight(settingId), fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            if (subtitle.isNotEmpty()) {
                OpalText(text = subtitle, fontSize = 11.5.sp, color = OpalPalette.TextSecondary)
            }
        }
        Spacer(Modifier.width(10.dp))
        OpalButton(
            label = actionLabel,
            compact = true,
            filled = filled,
            accent = accent,
            onClick = onClick,
        )
    }
}

@Composable
internal fun DexSettingsInlineChip(
    label: String,
    selected: Boolean,
    accent: Color = OpalPalette.AccentBlue,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = CircleShape
    val bg = if (selected) {
        accent.copy(alpha = if (OpalPalette.isDark) 0.28f else 0.16f)
    } else {
        OpalPalette.ChipFill
    }
    val borderCol = if (selected) {
        accent.copy(alpha = if (OpalPalette.isDark) 0.54f else 0.40f)
    } else {
        OpalPalette.BorderHairline
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(0.8.dp, borderCol, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        OpalText(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) accent else OpalPalette.TextSecondary,
            maxLines = 1,
        )
    }
}

internal fun settingsNavigationGroups(
    categories: List<DexSettingsCategory>, isZh: Boolean, customOrder: Boolean = false,
): List<Pair<String, List<DexSettingsCategory>>> =
    if (customOrder && categories.isNotEmpty()) listOf((if (isZh) "分类" else "Categories") to categories)
    else listOf(
        (if (isZh) "个性化" else "Personalization") to listOf(DexSettingsCategory.APPEARANCE, DexSettingsCategory.THEME, DexSettingsCategory.DOCK),
        (if (isZh) "工作空间" else "Workspace") to listOf(DexSettingsCategory.WINDOWS, DexSettingsCategory.DISPLAY_CAST, DexSettingsCategory.INPUT_IME, DexSettingsCategory.AUDIO),
        (if (isZh) "扩展" else "Extensions") to listOf(DexSettingsCategory.PLUGINS),
        (if (isZh) "系统" else "System") to listOf(DexSettingsCategory.SYSTEM_DIAG, DexSettingsCategory.ABOUT),
    ).map { (heading, entries) -> heading to entries.filter { it in categories } }.filter { it.second.isNotEmpty() }

@Composable
internal fun SettingsSearchField(query: String, onChange: (String) -> Unit, isZh: Boolean) {
    OpalTextInput(value = query, onValueChange = onChange,
        placeholder = if (isZh) "搜索设置" else "Search settings", modifier = Modifier.fillMaxWidth(),
        leading = { OpalGlyphIcon(ChromeGlyph.SEARCH, tint = OpalPalette.TextMuted, size = 15.dp) },
        trailing = if (query.isEmpty()) null else ({ OpalGlyphButton(ChromeGlyph.CLOSE, size = 20.dp, onClick = { onChange("") }) }),
    )
}

@Composable
internal fun SettingsNavRow(category: DexSettingsCategory, isZh: Boolean, selected: Boolean, compact: Boolean, onClick: () -> Unit) {
    val meta = category.meta()
    val fill by animateColorAsState(if (selected) OpalPalette.ChipActiveFill else Color.Transparent, tween(160), label = "settingsNavSelection")
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(fill)
        .desktopMotionClick(onClick = onClick).padding(horizontal = 9.dp, vertical = if (compact) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DexSettingsCategoryIconBadge(meta.glyph, meta.badgeColor, if (compact) 25.dp else 32.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            OpalText(meta.title(isZh), fontSize = if (compact) 13.sp else 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 2)
            if (!compact) OpalText(meta.subtitle(isZh), fontSize = 11.sp, color = OpalPalette.TextSecondary, maxLines = 2)
        }
        if (!compact) OpalText("›", color = OpalPalette.TextMuted, fontSize = 18.sp)
    }
}

@Composable
internal fun SettingsPageHeader(category: DexSettingsCategory, isZh: Boolean) {
    val meta = category.meta()
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)) {
        DexSettingsCategoryIconBadge(meta.glyph, meta.badgeColor, 40.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            OpalText(meta.title(isZh), fontSize = 21.sp, fontWeight = FontWeight.Bold)
            OpalText(meta.subtitle(isZh), fontSize = 12.sp, color = OpalPalette.TextSecondary, maxLines = 2)
        }
    }
}
