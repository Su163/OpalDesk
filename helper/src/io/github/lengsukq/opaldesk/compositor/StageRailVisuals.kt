package io.github.lengsukq.opaldesk.compositor

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.*

/** A single cached wallpaper lens for the whole rail. No per-thumbnail backdrop copies. */
@Composable
internal fun Modifier.stageRailGlass(lowMemory: Boolean): Modifier {
    val chrome = LocalDesktopChromeAppearance.current
    val colors = LocalOpalColors.current
    val shape = RoundedCornerShape(24.dp)
    if (lowMemory || chrome.glass <= 0 || !LocalOpalGlassBackdrop.current.active) {
        return clip(shape).background(colors.glassPopover.copy(alpha = 1f))
            .border(.75.dp, colors.borderSubtle, shape)
    }
    val fill = remember(colors, chrome.glass) {
        val top = desktopGlassTint(colors.glassPopoverTop, DesktopGlassPlane.MENU, colors.isDark, true, chrome.glass)
        val bottom = desktopGlassTint(colors.glassPopoverBottom, DesktopGlassPlane.MENU, colors.isDark, true, chrome.glass)
        Brush.linearGradient(0f to top, .6f to bottom, 1f to top)
    }
    return liquidGlassSurface(shape, fill = fill, elevation = 12.dp, borderWidth = .8.dp,
        effectAlphaScale = desktopGlassHighlights(colors.isDark, chrome.glass))
}

@Composable
internal fun StagePreviewTile(
    group: StageTaskGroup, label: String, members: List<CompositorWindow>, previews: Map<Int, Bitmap>,
    highlighted: Boolean, dragging: Boolean, modifier: Modifier,
) {
    val motion = LocalDesktopChromeAppearance.current
    val interactions = remember { MutableInteractionSource() }
    val over by interactions.collectIsHoveredAsState()
    val emphasis = highlighted || over
    val lift by animateFloatAsState(if (emphasis) 1f else 0f,
        DesktopMotionStyle.FOCUS.spec(motion), label = "stageTileLift")
    val opacity by animateFloatAsState(if (dragging) .38f else 1f,
        DesktopMotionStyle.PANEL_EXIT.spec(motion), label = "stageTileOpacity")
    val accent = OpalPalette.AccentBlue
    val ink = OpalPalette.TextPrimary
    val shape = RoundedCornerShape(17.dp)
    val primary = members.firstOrNull()
    val deferred = group.deferred.firstOrNull()
    val icon = when {
        primary != null -> rememberCatalogAppIcon(primary.pkg, primary.userId, primary.profileType)
        deferred != null -> rememberCatalogAppIcon(deferred.pkg, deferred.userId)
        else -> null
    }
    Column(modifier.hoverable(interactions).graphicsLayer {
        alpha = opacity
        scaleX = 1f + .025f * lift
        scaleY = scaleX
        translationY = -1.dp.toPx() * lift
    }.clip(shape).background(when {
        highlighted -> accent.copy(alpha = .22f)
        over -> ink.copy(alpha = .09f)
        else -> Color.Transparent
    }).padding(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val canvas = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(12.dp))
            .background(ink.copy(alpha = .075f))
        if (primary == null) {
            Box(canvas, contentAlignment = Alignment.Center) {
                if (icon != null) DesktopStyledAppIcon(icon, null, Modifier.size(27.dp))
                else OpalGlyphIcon(ChromeGlyph.STAGE_MANAGER, size = 22.dp)
            }
        } else {
            // Use the real aspect ratio. Side-by-side companions remain visible instead of
            // stacking multiple almost identical, obscured screenshots and borders.
            Row(canvas, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                val extra = members.drop(1).take(2)
                StageThumbnail(primary, previews, Modifier.weight(if (extra.size == 2) 1.65f else 1f).fillMaxHeight())
                if (extra.isNotEmpty()) {
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        extra.forEach { StageThumbnail(it, previews, Modifier.weight(1f).fillMaxWidth()) }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(18.dp).padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (icon != null) DesktopStyledAppIcon(icon, null, Modifier.size(16.dp),
                preserveProfileBadge = primary?.isSecondaryProfile == true)
            else OpalGlyphIcon(ChromeGlyph.STAGE_MANAGER, size = 15.dp, tint = ink)
            OpalText(label, Modifier.weight(1f), color = ink, fontWeight = FontWeight.Medium,
                fontSize = 11.sp, maxLines = 1, lineHeight = 14.sp)
            if (highlighted) Box(Modifier.size(5.dp).background(accent, RoundedCornerShape(50)))
        }
    }
}

@Composable
private fun StageThumbnail(win: CompositorWindow, previews: Map<Int, Bitmap>, modifier: Modifier) {
    val bitmap = previews[win.windowId]?.takeUnless { it.isRecycled }
        ?: LiveWindowPreviewRegistry.getCachedPreview(win.windowId)
    if (bitmap != null) {
        Image(bitmap.asImageBitmap(), null, modifier, contentScale = ContentScale.Fit)
    } else {
        val app = rememberCatalogAppIcon(win.pkg, win.userId, win.profileType)
        Box(modifier, contentAlignment = Alignment.Center) {
            if (app != null) DesktopStyledAppIcon(app, null, Modifier.size(24.dp), preserveProfileBadge = win.isSecondaryProfile)
            else OpalGlyphIcon(ChromeGlyph.STAGE_MANAGER, size = 16.dp)
        }
    }
}

@Composable
internal fun StageNewGroup(
    description: String, title: String?, emphasized: Boolean, enabled: Boolean, modifier: Modifier,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val active = emphasized || hovered
    val motion = LocalDesktopChromeAppearance.current
    val scale by animateFloatAsState(when {
        pressed -> .94f
        active -> 1.045f
        else -> 1f
    }, (if (pressed) DesktopMotionStyle.PRESS else DesktopMotionStyle.RELEASE).spec(motion), label = "stageNewGroup")
    val tint = OpalPalette.AccentBlue
    val cyan = OpalPalette.AccentCyan
    val film = remember(tint, cyan, active) {
        Brush.linearGradient(listOf(cyan.copy(alpha = if (active) .32f else .16f),
            tint.copy(alpha = if (active) .29f else .12f)))
    }
    Column(modifier.pointerHoverIcon(PointerIcon.Hand)
        .semantics { contentDescription = description }
        .clickable(enabled = enabled, interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            alpha = if (enabled) 1f else .48f
        }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
        Box(Modifier.size(42.dp).background(film, RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(24.dp)) {
                val unit = size.minDimension / 24f
                val radius = CornerRadius(2.7f * unit)
                val tile = Size(8.4f * unit, 8.4f * unit)
                drawRoundRect(tint, Offset(1.6f * unit, 1.6f * unit), tile, radius)
                drawRoundRect(tint.copy(alpha = .72f), Offset(14f * unit, 1.6f * unit), tile, radius)
                drawRoundRect(tint.copy(alpha = .72f), Offset(1.6f * unit, 14f * unit), tile, radius)
                val center = Offset(18.2f * unit, 18.2f * unit)
                val dx = Offset(4f * unit, 0f)
                val dy = Offset(0f, 4f * unit)
                drawLine(tint, center - dx, center + dx, 2.5f * unit, StrokeCap.Round)
                drawLine(tint, center - dy, center + dy, 2.5f * unit, StrokeCap.Round)
            }
        }
        if (title != null) OpalText(title, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** The expanded button points back to its own edge, not always to the left. */
@Composable
internal fun StageRailHandle(
    rail: StageRailPlan, description: String, expanded: Boolean, modifier: Modifier, onClick: () -> Unit,
) {
    val rotation = when {
        rail.bottom -> 0f
        rail.horizontal -> 180f
        rail.right -> -90f
        else -> 90f
    }
    val source = remember { MutableInteractionSource() }
    val over by source.collectIsHoveredAsState()
    val height = if (expanded) 44.dp else 20.dp
    val width = if (expanded) 44.dp else 62.dp
    Box(modifier.size(if (rail.horizontal) width else height, if (rail.horizontal) height else width)
        .pointerHoverIcon(PointerIcon.Hand).clip(RoundedCornerShape(50))
        .background(if (expanded) Color.Transparent else OpalPalette.GlassPopover)
        .semantics { contentDescription = description }
        .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Box(Modifier.graphicsLayer { rotationZ = if (expanded) rotation else rotation + 180f }) {
            OpalGlyphIcon(ChromeGlyph.CHEVRON_DOWN, tint = if (over) OpalPalette.AccentBlue else OpalPalette.TextPrimary,
                size = if (expanded) 17.dp else 14.dp)
        }
    }
}
