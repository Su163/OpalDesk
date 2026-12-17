package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.compositor.AppCatalogRepository
import io.github.lengsukq.opaldesk.compositor.InstalledAppEntry
import io.github.lengsukq.opaldesk.gamepad.*
import kotlin.math.roundToInt

@Composable
internal fun AppTouchEditor(zh: Boolean) {
    val context = LocalContext.current
    val title = { cn: String, en: String -> if (zh) cn else en }
    val apps by produceState<List<InstalledAppEntry>?>(null, context) {
        value = AppCatalogRepository.loadLaunchableApps(context).filter { it.pkg != context.packageName }.distinctBy { it.appKey }
    }
    var app by remember { mutableStateOf<InstalledAppEntry?>(null) }
    var query by remember { mutableStateOf("") }
    val selected = app
    if (selected == null) {
        BasicTextField(query, { query = it.take(80) }, singleLine = true,
            textStyle = TextStyle(color = OpalPalette.TextPrimary, fontSize = 14.sp),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { input ->
                if (query.isBlank()) OpalText(title("搜索应用或包名", "Search apps or package names"), color = OpalPalette.TextMuted)
                input()
            })
        val matching = remember(apps, query) { apps.orEmpty().filter {
            it.label.contains(query, true) || it.pkg.contains(query, true)
        } }
        if (matching.isEmpty()) OpalText(if (apps == null) title("正在加载应用…", "Loading apps…")
            else title("没有匹配应用", "No matching apps"), fontSize = 13.sp)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
            items(matching, key = { it.appKey }) { entry ->
                OpalButton(appLabel(entry, zh), { app = entry }, filled = false, compact = true, modifier = Modifier.fillMaxWidth())
            }
        }
        return
    }
    OpalButton(title("更换应用", "Choose another app"), { app = null }, filled = false, compact = true)
    OpalText(appLabel(selected, zh), fontSize = 16.sp)
    key(selected.appKey) { AppTouchProfileEditor(selected.appKey, zh) }
}

private fun appLabel(app: InstalledAppEntry, zh: Boolean): String =
    if (app.userId == 0) "${app.label} · ${app.pkg}" else
        "${app.label} · ${app.pkg} · ${if (zh) "用户" else "User"} ${app.userId}"

@Composable
private fun AppTouchProfileEditor(appKey: String, zh: Boolean) {
    val context = LocalContext.current
    val title = { cn: String, en: String -> if (zh) cn else en }
    val controller by GamepadPreferences.profile.collectAsState(GamepadPreferences.load(context))
    var saved by remember { mutableStateOf(AppTouchProfiles.get(context, appKey)) }
    var draft by remember { mutableStateOf(saved) }
    var button by remember { mutableStateOf<PadButton?>(PadButton.A) }
    var learning by remember { mutableStateOf(false) }
    var landscape by remember { mutableStateOf(true) }
    val eligible = controller.device.isNotBlank()
    val preview = remember { Any() }
    DisposableEffect(preview, controller.device) {
        GamepadPreview.start(preview, controller.device)
        onDispose { GamepadPreview.stop(preview) }
    }
    LaunchedEffect(GamepadPreview.buttonRevision) {
        if (!learning) return@LaunchedEffect
        val detected = GamepadPreview.lastButton ?: return@LaunchedEffect
        if (detected.isLockChord || controller.action(detected) == PadAction.PAUSE) return@LaunchedEffect
        button = detected
        if (detected !in draft.buttons) draft = draft.copy(buttons = draft.buttons + (detected to TouchBinding(TouchZoneKind.TAP, TouchZone(.5f, .5f))))
        learning = false
    }
    val activeButton = button
    val binding = activeButton?.let(draft.buttons::get)
    val selected = if (activeButton == null) draft.stickZone else binding?.zone
    val allowed = activeButton == null || (!activeButton.isLockChord && controller.action(activeButton) != PadAction.PAUSE)
    fun editZoneFor(id: PadButton?, zone: TouchZone) {
        if (!zone.valid() || (id != null && (id.isLockChord || controller.action(id) == PadAction.PAUSE))) return
        draft = if (id == null) draft.copy(stickZone = zone)
        else draft.copy(buttons = draft.buttons + (id to TouchBinding(draft.buttons[id]?.kind ?: TouchZoneKind.TAP, zone)))
    }
    fun editZone(zone: TouchZone) = editZoneFor(activeButton, zone)
    OpalSwitchRow(title("启用此应用的触点映射", "Enable touch mapping for this app"),
        title("先聚焦应用，再长按 LB + RB 选择并锁定该窗口。不会在后台控制应用。",
            "Focus the app, then hold LB + RB and lock its window. Never controls in the background."),
        draft.enabled, { draft = draft.copy(enabled = it) })
    OpalText(title("支持一个摇杆与一个按键同时操作。额外按键不排队。", "Use one stick and one button together. Extra presses aren’t queued."),
        fontSize = 12.sp, color = OpalPalette.TextSecondary)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OpalButton(title("学习按键", "Learn button"), { if (eligible) learning = !learning }, filled = learning, compact = true)
        OpalButton(if (landscape) title("横屏比例", "Landscape") else title("竖屏比例", "Portrait"),
            { landscape = !landscape }, filled = false, compact = true)
    }
    ControllerReadout(zh, eligible, learning)
    val zones = draft.buttons.map { it.key to it.value.zone } +
        listOfNotNull(draft.stickZone?.let { null to it })
    TouchZoneGrid(selected, zones, activeButton, landscape, ::editZoneFor) { button = it }
    if (activeButton != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val choices = PadButton.entries.filter { !it.isLockChord && controller.action(it) != PadAction.PAUSE }
            val next = if (choices.isEmpty()) null else choices[(choices.indexOf(activeButton) + 1) % choices.size]
            OpalButton(activeButton.label, { button = next }, filled = false, compact = true)
            OpalButton(title("设为点按", "Tap"), {
                if (allowed) draft = draft.copy(buttons = draft.buttons +
                    (activeButton to TouchBinding(TouchZoneKind.TAP, selected ?: TouchZone(.5f, .5f))))
            }, filled = binding?.kind == TouchZoneKind.TAP, compact = true)
            OpalButton(title("设为按住", "Hold"), {
                if (allowed) draft = draft.copy(buttons = draft.buttons +
                    (activeButton to TouchBinding(TouchZoneKind.HOLD, selected ?: TouchZone(.5f, .5f))))
            }, filled = binding?.kind == TouchZoneKind.HOLD, compact = true)
        }
        OpalButton(title("编辑摇杆区域", "Edit joystick zone"), { button = null }, filled = false, compact = true)
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            OpalButton(title("左摇杆", "Left stick"), { draft = draft.copy(stick = PadStick.LEFT, stickZone = selected ?: TouchZone(.25f, .75f)) },
                filled = draft.stick == PadStick.LEFT && selected != null, compact = true)
            OpalButton(title("右摇杆", "Right stick"), { draft = draft.copy(stick = PadStick.RIGHT, stickZone = selected ?: TouchZone(.25f, .75f)) },
                filled = draft.stick == PadStick.RIGHT && selected != null, compact = true)
            OpalButton(title("编辑按键", "Edit buttons"), { button = PadButton.A }, filled = false, compact = true)
        }
    }
    if (selected != null) TouchZoneNudge(selected, activeButton == null, zh, ::editZone)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (selected != null) OpalButton(title("移除触点", "Remove zone"), {
            draft = if (activeButton == null) draft.copy(stickZone = null) else draft.copy(buttons = draft.buttons - activeButton)
        }, filled = false, compact = true)
        if (draft != saved) OpalButton(title("保存方案", "Save profile"), {
            AppTouchProfiles.save(context, appKey, draft)
            saved = AppTouchProfiles.get(context, appKey)
            draft = saved
        }, compact = true)
    }
}

@Composable
private fun ControllerReadout(zh: Boolean, eligible: Boolean, learning: Boolean) {
    val axes = GamepadPreview.axes
    fun xy(v: PadVector) = "${(v.x * 100).roundToInt()}, ${(v.y * 100).roundToInt()}"
    val status = when {
        !eligible -> if (zh) "先在实体手柄中选择设备；仍可手动设置触点。" else "Choose a device in Physical Gamepad first; manual editing is still available."
        learning -> if (zh) "按下要学习的按键。预览不会触发应用操作。" else "Press a button to learn it. Preview never sends app input."
        else -> "L (${xy(axes.left)}) · R (${xy(axes.right)}) · ${GamepadPreview.lastButton?.label ?: "—"}"
    }
    OpalText(status, fontSize = 12.sp, color = OpalPalette.TextSecondary)
}

@Composable
private fun TouchZoneGrid(selected: TouchZone?, zones: List<Pair<PadButton?, TouchZone>>,
    button: PadButton?, landscape: Boolean, move: (PadButton?, TouchZone) -> Unit, choose: (PadButton?) -> Unit) {
    val current by rememberUpdatedState(selected)
    val chosen by rememberUpdatedState(button)
    val list by rememberUpdatedState(zones)
    val update by rememberUpdatedState(move)
    val select by rememberUpdatedState(choose)
    val accent = OpalPalette.TextPrimary
    Canvas(Modifier.fillMaxWidth().aspectRatio(if (landscape) 1.65f else .68f).pointerInput(Unit) {
        var dragging: TouchZone? = null
        var dragId: PadButton? = null
        detectDragGestures(onDragStart = { point ->
            val px = point.x / size.width.coerceAtLeast(1)
            val py = point.y / size.height.coerceAtLeast(1)
            val hit = list.lastOrNull { (_, zone) -> kotlin.math.abs(zone.x - px) < .09f && kotlin.math.abs(zone.y - py) < .09f }
            dragId = if (hit != null) hit.first else chosen
            if (hit != null) select(hit.first)
            dragging = hit?.second ?: current ?: TouchZone(px.coerceIn(0f, 1f), py.coerceIn(0f, 1f))
        }, onDragEnd = { dragging = null }, onDragCancel = { dragging = null }) { change, delta ->
            val before = dragging ?: return@detectDragGestures
            val after = before.copy(x = (before.x + delta.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                y = (before.y + delta.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f))
            change.consume()
            dragging = after
            update(dragId, after)
        }
    }) {
        drawRect(Color(0xff19273a))
        for (i in 1..7) {
            val x = size.width * i / 8; val y = size.height * i / 8
            drawLine(Color.White.copy(alpha = .11f), Offset(x, 0f), Offset(x, size.height))
            drawLine(Color.White.copy(alpha = .11f), Offset(0f, y), Offset(size.width, y))
        }
        zones.forEach { (id, zone) ->
            val at = Offset(zone.x * size.width, zone.y * size.height)
            val isSelected = id == button
            if (id == null) drawOval(Color(0xff7dd3fc).copy(alpha = .21f),
                Offset(at.x - zone.radius * size.width, at.y - zone.radius * size.height),
                androidx.compose.ui.geometry.Size(zone.radius * size.width * 2, zone.radius * size.height * 2))
            drawCircle(Color(0xff38bdf8), if (isSelected) 8.dp.toPx() else 5.dp.toPx(), at)
            if (isSelected) drawCircle(accent, 10.dp.toPx(), at, style = Stroke(1.dp.toPx()))
        }
    }
}

@Composable
private fun TouchZoneNudge(selected: TouchZone, stick: Boolean, zh: Boolean, move: (TouchZone) -> Unit) {
    OpalText("X ${(selected.x * 100).roundToInt()}% · Y ${(selected.y * 100).roundToInt()}%" +
        if (stick) " · R ${(selected.radius * 100).roundToInt()}%" else "", fontSize = 12.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("←" to (-.025f to 0f), "→" to (.025f to 0f), "↑" to (0f to -.025f), "↓" to (0f to .025f))
            .forEach { (label, delta) ->
                OpalButton(label, { move(selected.copy(x = (selected.x + delta.first).coerceIn(0f, 1f),
                    y = (selected.y + delta.second).coerceIn(0f, 1f))) }, filled = false, compact = true)
            }
        if (stick) {
            OpalButton(if (zh) "半径 −" else "Radius −", { move(selected.copy(radius = (selected.radius - .02f).coerceAtLeast(.04f))) },
                filled = false, compact = true)
            OpalButton("+", { move(selected.copy(radius = (selected.radius + .02f).coerceAtMost(.30f))) }, filled = false, compact = true)
        }
    }
}
