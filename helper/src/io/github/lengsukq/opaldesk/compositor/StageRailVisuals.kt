package io.github.lengsukq.opaldesk.compositor

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
    rail: StageRailPlan, group: StageTaskGroup, label: String, members: List<CompositorWindow>, previews: Map<Int, Bitmap>,
    highlighted: Boolean, dragging: Boolean, modifier: Modifier, previewModifier: Modifier,
) {
    val motion = LocalDesktopChromeAppearance.current
    val interactions = remember { MutableInteractionSource() }
    val over by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val emphasis = highlighted || over || focused
    val lift by animateFloatAsState(if (emphasis) 1f else 0f,
        DesktopMotionStyle.FOCUS.spec(motion), label = "stageTileLift")
    val opacity by animateFloatAsState(if (dragging) .38f else 1f,
        DesktopMotionStyle.PANEL_EXIT.spec(motion), label = "stageTileOpacity")
    val accent = OpalPalette.AccentBlue
    val ink = OpalPalette.TextPrimary
    val shape = RoundedCornerShape(9.dp)
    val primary = members.firstOrNull()
    val deferred = group.deferred.firstOrNull()
    val icon = when {
        primary != null -> rememberCatalogAppIcon(primary.pkg, primary.userId, primary.profileType)
        deferred != null -> rememberCatalogAppIcon(deferred.pkg, deferred.userId)
        else -> null
    }
    val shown = members.take(3)
    // Only read existing snapshots. The sampler in StageTaskRail remains the sole producer.
    val shots = shown.map { window ->
        previews[window.windowId]?.takeUnless { it.isRecycled }
            ?: LiveWindowPreviewRegistry.getCachedPreview(window.windowId)
    }
    val ratios = shown.mapIndexed { index, window ->
        val shot = shots[index]
        when {
            shot != null -> shot.width.toFloat() / shot.height
            window.isLive && window.contentHeight > 0 -> window.contentWidth.toFloat() / window.contentHeight
            else -> 1f
        }
    }
    val layout = remember(rail, ratios) { StageRailTileLayout.resolve(rail, ratios) }
    val tint = when {
        highlighted -> accent.copy(alpha = .22f)
        over || focused -> ink.copy(alpha = .09f)
        else -> Color.Transparent
    }
    Column(modifier.size(layout.widthDp.dp, layout.heightDp.dp).hoverable(interactions)
        .focusable(interactionSource = interactions).graphicsLayer {
        alpha = opacity
        scaleX = 1f + .025f * lift
        scaleY = scaleX
        translationY = -1.dp.toPx() * lift
    }.background(tint, shape).then(if (highlighted) Modifier.border(1.dp, accent, shape) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally) {
        // No fixed-width gray frame behind a portrait image. Only the visible art starts a drag.
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            if (primary == null || (shown.size == 1 && shots.first() == null)) {
                Box(previewModifier.size(minOf(layout.heightDp - layout.captionDp, 36f).dp), contentAlignment = Alignment.Center) {
                    if (icon != null) DesktopStyledAppIcon(icon, null, Modifier.size(28.dp),
                        preserveProfileBadge = primary?.isSecondaryProfile == true)
                    else OpalGlyphIcon(ChromeGlyph.STAGE_MANAGER, size = 23.dp)
                }
            } else {
                Row(previewModifier.size(layout.previewWidthDp.dp, layout.previewHeightDp.dp),
                    horizontalArrangement = Arrangement.spacedBy(StageRailTileLayout.GAP_DP.dp)) {
                    StageThumbnail(primary, shots.first(), Modifier.weight(layout.primaryWeight).fillMaxHeight())
                    if (shown.size > 1) {
                        Column(Modifier.weight(layout.stackWeight).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(StageRailTileLayout.GAP_DP.dp)) {
                            layout.stackHeights.forEachIndexed { index, weight ->
                                StageThumbnail(shown[index + 1], shots[index + 1], Modifier.weight(weight).fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
        // This entire strip, including icons and unused space, remains a native scroll target.
        Row(Modifier.fillMaxWidth().height(layout.captionDp.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)) {
            if (icon != null && shots.firstOrNull() != null && (label.length <= 2 || layout.widthDp >= 66f)) {
                DesktopStyledAppIcon(icon, null, Modifier.size(14.dp), preserveProfileBadge = primary?.isSecondaryProfile == true)
            }
            OpalText(label, Modifier.weight(1f, fill = false), color = if (highlighted) accent else ink,
                fontWeight = FontWeight.Medium, fontSize = 11.sp, maxLines = 1, lineHeight = 14.sp)
        }
    }
}

@Composable
private fun StageThumbnail(win: CompositorWindow, bitmap: Bitmap?, modifier: Modifier) {
    if (bitmap != null && !bitmap.isRecycled) {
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
internal fun StageRailAction(
    description: String, manage: Boolean, emphasized: Boolean, enabled: Boolean, modifier: Modifier,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val active = emphasized || hovered || focused
    val motion = LocalDesktopChromeAppearance.current
    val scale by animateFloatAsState(when {
        pressed -> .94f
        active -> 1.045f
        else -> 1f
    }, (if (pressed) DesktopMotionStyle.PRESS else DesktopMotionStyle.RELEASE).spec(motion), label = "stageRailAction")
    val tint = OpalPalette.AccentBlue
    val cyan = OpalPalette.AccentCyan
    val film = remember(tint, cyan, active) {
        Brush.linearGradient(listOf(cyan.copy(alpha = if (active) .32f else .16f),
            tint.copy(alpha = if (active) .29f else .12f)))
    }
    Box(modifier.pointerHoverIcon(PointerIcon.Hand)
        .semantics { contentDescription = description }
        .clickable(enabled = enabled, interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            alpha = if (enabled) 1f else .48f
        }, contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize(.84f).background(film, RoundedCornerShape(35)), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize(.59f)) {
                val unit = size.minDimension / 24f
                if (manage) {
                    for (i in -1..1) drawCircle(tint, 2.2f * unit, center + Offset(i * 7f * unit, 0f))
                    return@Canvas
                }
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
