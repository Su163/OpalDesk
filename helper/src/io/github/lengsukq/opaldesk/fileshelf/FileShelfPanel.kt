package io.github.lengsukq.opaldesk.fileshelf

import android.content.Intent
import android.widget.Toast
import android.view.ViewTreeObserver
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.*
import kotlinx.coroutines.launch

/** A shelf is a desktop surface, not a second window compositor. Only explicit drops dispatch. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FileShelfOverlay(
    windows: List<CompositorWindow>,
    onDismiss: () -> Unit,
    panelModifier: Modifier,
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val files by FileShelfStore.files.collectAsState()
    val latestWindows by rememberUpdatedState(windows)
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }
    var panelBounds by remember { mutableStateOf<Rect?>(null) }
    val guard = remember { FileShelfDropGuard() }
    var drag by remember { mutableStateOf<FileShelfDropGuard.Gesture?>(null) }
    var highlighted by remember { mutableStateOf<CompositorWindow?>(null) }
    var dragPoint by remember { mutableStateOf<Offset?>(null) }
    val view = LocalView.current
    var delivering by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var dockLeft by remember { mutableStateOf(true) }
    val currentSelected by rememberUpdatedState(selected)
    val latestFiles by rememberUpdatedState(files)
    LaunchedEffect(Unit) { FileShelfStore.load(ctx) }
    LaunchedEffect(files) { selected = selected.intersect(files.map { it.id }.toSet()) }

    fun clearDrag(gesture: FileShelfDropGuard.Gesture) {
        if (drag !== gesture) return
        drag = null
        dragPoint = null
        highlighted = null
    }
    fun cancelDrag(gesture: FileShelfDropGuard.Gesture) {
        guard.cancel(gesture)
        clearDrag(gesture)
    }
    DisposableEffect(view) {
        val observer = view.viewTreeObserver
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (!focused) drag?.let(::cancelDrag)
        }
        observer.addOnWindowFocusChangeListener(listener)
        onDispose {
            if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener)
            drag?.let(::cancelDrag)
        }
    }

    fun targetAt(point: Offset): CompositorWindow? {
        if (panelBounds?.contains(point) != false) return null
        val x = point.x - rootOrigin.x
        val y = point.y - rootOrigin.y
        return latestWindows.sortedByDescending { it.zOrder }.firstOrNull {
            !it.isMinimized && x >= it.frame.left && x < it.frame.right &&
                y >= it.frame.top && y < it.frame.bottom
        }?.takeIf(FileShelfDelivery::isEligible)
    }

    // A scene update may revoke the hint but may not select a new recipient under a stationary pointer.
    val currentDrag = drag
    val target = highlighted?.takeIf { FileShelfDropGuard.sameWindow(it, dragPoint?.let(::targetAt)) }
    Box(Modifier.fillMaxSize().zIndex(10_028f).onGloballyPositioned { rootOrigin = it.positionInRoot() }) {
        if (target != null && currentDrag != null) {
            Box(Modifier.offset { IntOffset(target.frame.left, target.frame.top) }
                .size(with(density) { target.frame.width.toDp() }, with(density) { target.frame.height.toDp() })
                .drawWithContent { drawContent(); guard.painted(currentDrag, target) }
                .border(2.dp, OpalPalette.AccentBlue, OpalShapes.card)
                .background(OpalPalette.AccentBlue.copy(alpha = .12f), OpalShapes.card),
                contentAlignment = Alignment.Center) {
                OpalText(stringResource(R.string.file_shelf_drop_here, target.title),
                    fontWeight = FontWeight.SemiBold, modifier = Modifier
                        .background(OpalPalette.LiquidPopoverFill, OpalShapes.compact).padding(12.dp))
            }
        }
        Column(panelModifier.align(if (dockLeft) Alignment.BottomStart else Alignment.BottomEnd).widthIn(max = 380.dp).fillMaxWidth()
            .onGloballyPositioned { panelBounds = it.boundsInRoot() }
            .graphicsLayer { alpha = if (dragPoint != null) .12f else 1f }
            .desktopPanelEntrance(travelDp = 5f)
            .liquidGlassSurface(OpalShapes.card, fill = OpalPalette.LiquidPopoverFill,
                rim = OpalPalette.LiquidGlassRim, elevation = 16.dp).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OpalGlyphIcon(ChromeGlyph.FILE_SHELF, size = 22.dp)
                Spacer(Modifier.width(8.dp))
                OpalText(stringResource(R.string.file_shelf_title), fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp, modifier = Modifier.weight(1f))
                ShelfAction(stringResource(R.string.file_shelf_dock_side)) { dockLeft = !dockLeft }
                ShelfIconAction(ChromeGlyph.CLOSE, stringResource(R.string.shelf_close), onDismiss)
            }
            val shelfListState = rememberLazyListState()
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 316.dp)
                .desktopMouseWheel(shelfListState), state = shelfListState,
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item {
                    OpalText(stringResource(if (files.isEmpty()) R.string.file_shelf_empty else R.string.file_shelf_hint),
                        color = OpalPalette.TextSecondary, fontSize = 12.sp)
                }
                if (files.isNotEmpty()) item {
                    OpalTextInput(value = search, onValueChange = { search = it },
                        placeholder = stringResource(R.string.file_shelf_search), modifier = Modifier.fillMaxWidth())
                }
                items(files.filter { search.isBlank() || it.name.contains(search, true) || it.mime.contains(search, true) }, key = { it.id }) { file ->
                    var handleOrigin by remember { mutableStateOf(Offset.Zero) }
                    Row(Modifier.fillMaxWidth()
                        .clip(OpalShapes.compact)
                        .background(if (file.id in selected) OpalPalette.ChipActiveFill else OpalPalette.GlassSurface)
                        .toggleable(value = file.id in selected, role = Role.Checkbox, onValueChange = { checked ->
                            selected = if (checked) selected + file.id else selected - file.id
                        }).heightIn(min = 44.dp).padding(horizontal = 10.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        OpalText(if (file.id in selected) "✓" else "○", color = OpalPalette.AccentBlue)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            OpalText(file.name, fontSize = 13.sp, maxLines = 1)
                            OpalText(file.mime, fontSize = 10.sp, color = OpalPalette.TextSecondary, maxLines = 1)
                        }
                        val dragLabel = stringResource(R.string.shelf_drag_file, file.name)
                        Box(Modifier.size(44.dp).onGloballyPositioned { handleOrigin = it.positionInRoot() }
                            .semantics { contentDescription = dragLabel }
                            .pointerInput(file.id) {
                            trackFileShelfHandle(
                                begin = { localPoint ->
                                    if (delivering || !view.hasWindowFocus()) null
                                    else guard.begin(if (file.id in currentSelected) currentSelected else setOf(file.id))
                                        ?.also { gesture -> drag = gesture; dragPoint = handleOrigin + localPoint }
                                },
                                move = { gesture, localPoint ->
                                    if (guard.owns(gesture)) {
                                        val point = handleOrigin + localPoint
                                        val candidate = targetAt(point)
                                        guard.hover(gesture, candidate)
                                        highlighted = candidate
                                        dragPoint = point
                                    }
                                },
                                cancel = ::cancelDrag,
                                release = { gesture, localPoint ->
                                    if (guard.owns(gesture)) {
                                        val destination = guard.release(gesture, targetAt(handleOrigin + localPoint))
                                        val payload = latestFiles.filter { it.id in gesture.files }
                                        clearDrag(gesture)
                                        if (destination == null || payload.size != gesture.files.size) {
                                            Toast.makeText(ctx, R.string.file_shelf_target_missing, Toast.LENGTH_SHORT).show()
                                        } else if (!delivering && view.hasWindowFocus()) {
                                            selected = gesture.files
                                            delivering = true
                                            scope.launch {
                                                try {
                                                    val message = when (FileShelfDelivery.shareTo(ctx, destination, payload)) {
                                                        FileShelfDelivery.Result.REQUESTED -> R.string.file_shelf_dispatched
                                                        FileShelfDelivery.Result.UNAVAILABLE -> R.string.file_shelf_failed
                                                        FileShelfDelivery.Result.TARGET_CHANGED -> R.string.file_shelf_target_missing
                                                        FileShelfDelivery.Result.UNVERIFIED -> R.string.file_shelf_unverified
                                                        FileShelfDelivery.Result.NOT_ALLOWED -> R.string.file_shelf_target_failed
                                                    }
                                                    Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()
                                                } finally { delivering = false }
                                            }
                                        }
                                    }
                                },
                            )
                            }, contentAlignment = Alignment.Center) {
                            OpalText("⠿", color = OpalPalette.TextSecondary, fontSize = 20.sp)
                        }
                        ShelfIconAction(ChromeGlyph.TRASH, stringResource(R.string.shelf_remove_file, file.name), onClick = {
                            scope.launch { FileShelfStore.remove(ctx, setOf(file.id)) }
                        })
                    }
                }
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ShelfAction(stringResource(R.string.file_shelf_add)) {
                    runCatching {
                        ctx.startActivity(Intent(ctx, FileShelfImportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure { Toast.makeText(ctx, R.string.file_shelf_failed, Toast.LENGTH_SHORT).show() }
                }
                if (selected.isNotEmpty()) {
                    ShelfAction(stringResource(R.string.file_shelf_share)) {
                        if (!delivering) scope.launch {
                            delivering = true
                            try {
                                val payload = files.filter { it.id in selected }
                                if (FileShelfDelivery.readable(ctx, payload) && FileShelfDelivery.share(ctx, payload)) onDismiss()
                                else Toast.makeText(ctx, R.string.file_shelf_failed, Toast.LENGTH_SHORT).show()
                            } finally { delivering = false }
                        }
                    }
                    ShelfAction(stringResource(R.string.file_shelf_remove)) {
                        val ids = selected
                        scope.launch { FileShelfStore.remove(ctx, ids) }
                    }
                }
            }
            OpalText(stringResource(R.string.file_shelf_limit), color = OpalPalette.TextSecondary, fontSize = 10.sp)
        }
        dragPoint?.let { point ->
            val count = drag?.files?.size ?: 0
            if (count > 0) Box(Modifier.offset {
                IntOffset((point.x - rootOrigin.x + 12.dp.toPx()).toInt(), (point.y - rootOrigin.y + 12.dp.toPx()).toInt())
            }.background(OpalPalette.LiquidPopoverFill, OpalShapes.compact).padding(8.dp)) {
                OpalText(stringResource(R.string.file_shelf_selected, count), fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ShelfAction(label: String, action: () -> Unit) {
    Box(Modifier.clip(OpalShapes.compact).background(OpalPalette.ChipFill)
        .semantics { role = Role.Button }.desktopMotionClick(onClick = action)
        .heightIn(min = 44.dp).padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
        OpalText(label, color = OpalPalette.AccentBlue, fontSize = 12.sp)
    }
}

@Composable
private fun ShelfIconAction(glyph: ChromeGlyph, label: String, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(OpalShapes.compact)
        .semantics { contentDescription = label; role = Role.Button }
        .desktopMotionClick(onClick = onClick), contentAlignment = Alignment.Center) {
        OpalGlyphIcon(glyph, size = 17.dp)
    }
}
