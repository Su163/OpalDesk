package io.github.lengsukq.opaldesk.gamepadpanel

import android.app.Activity
import android.app.Dialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** A host-owned dialog. It never grabs system input or creates a transport. */
class TouchGamepadDialog(private val owner: Activity, port: TouchGamepadPort?, preferClassic: Boolean = false) : Dialog(owner) {
    private val admin = port as? TouchGamepadAdmin
    private var invites = emptyList<TouchGamepadInvite>()
    private val inviteStrip = linear(LinearLayout.VERTICAL)
    private val input = TouchGamepadUiSession(port)
    private val handler = Handler(Looper.getMainLooper())
    private val preferences = owner.getSharedPreferences("opal_touch_gamepad", 0)
    private var classic = preferences.getBoolean("classic", preferClassic)
    private var state = TouchGamepadState()
    private var status: TouchGamepadStatus = TouchGamepadStatus.Unavailable
    private var heartbeat = 0L
    private var hadFocus = false
    private var stopped = false
    private var clearing = false
    private val controls = mutableListOf<PadTouchView>()
    private val zh = owner.resources.configuration.let {
        @Suppress("DEPRECATION")
        val locale = if (android.os.Build.VERSION.SDK_INT >= 24) it.locales[0] else it.locale
        locale.language == "zh"
    }
    private fun tr(chinese: String, english: String) = if (zh) chinese else english
    private fun dp(value: Int) = (value * owner.resources.displayMetrics.density + .5f).toInt()
    private val body = linear(LinearLayout.VERTICAL)
    private val statusLabel = label("", 13f)
    private val connect = chip(tr("申请玩家位", "Request a player slot")) { input.request() }
    private val layout = chip(layoutName()) {
        releaseControls()
        classic = !classic
        preferences.edit().putBoolean("classic", classic).apply()
        rebuild()
    }
    private val controlDeck = linear(LinearLayout.VERTICAL)
    private val poll = object : Runnable {
        override fun run() {
            if (!isShowing || stopped) return
            if (focused()) updateStatus()
            handler.postDelayed(this, 75L)
        }
    }

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        body.setPadding(dp(14), dp(12), dp(14), dp(13))
        body.background = bg(0xff11192c.toInt(), 0xff465d82.toInt(), 24)
        body.addView(linear(LinearLayout.HORIZONTAL).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label(tr("虚拟手柄", "Touch gamepad"), 19f).apply {
                typeface = Typeface.DEFAULT_BOLD
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(chip(tr("关闭", "Close")) { dismiss() })
        })
        body.addView(statusLabel)
        body.addView(linear(LinearLayout.HORIZONTAL).apply {
            addView(layout, LinearLayout.LayoutParams(0, -2, 1f))
            addView(connect, LinearLayout.LayoutParams(0, -2, 1f))
        })
        body.addView(inviteStrip)
        body.addView(controlDeck, LinearLayout.LayoutParams(-1, -2))
        setContentView(ScrollView(owner).apply {
            isFillViewport = false
            clipToPadding = false
            addView(body, ViewGroup.LayoutParams(-1, -2))
        })
        setCanceledOnTouchOutside(true)
        rebuild()
        updateStatus()
    }

    override fun onStart() {
        super.onStart()
        stopped = false
        window?.setBackgroundDrawableResource(android.R.color.transparent)
        val configuration = owner.resources.configuration
        val width = dp((configuration.screenWidthDp - 20).coerceIn(280, 680))
        val height = dp((configuration.screenHeightDp - 16).coerceAtLeast(250))
        window?.setLayout(width, minOf(height, dp(425)))
        handler.post(poll)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hadFocus = true
        else if (hadFocus) {
            releaseControls()
            input.close()
            status = TouchGamepadStatus.Unavailable
            updateStatus()
        }
    }

    override fun onStop() {
        stopped = true
        handler.removeCallbacks(poll)
        releaseControls()
        input.close()
        super.onStop()
    }

    private fun updateStatus() {
        val next = input.update()
        if (next != status) {
            status = next
            releaseControls()
        }
        statusLabel.text = when (val value = status) {
            is TouchGamepadStatus.Active -> tr("玩家 ${value.slot} · 已连接", "Player ${value.slot} · Connected")
            TouchGamepadStatus.Waiting -> tr("等待主机批准 · 当前仅试按", "Waiting for host approval · Preview only")
            TouchGamepadStatus.Denied -> tr("未获得玩家位 · 当前仅试按", "No player slot granted · Preview only")
            TouchGamepadStatus.Ready -> tr("未加入 · 可以先试按", "Not joined · Preview available")
            TouchGamepadStatus.Unavailable -> tr("当前会话不支持控制 · 仅预览", "This session cannot be controlled · Preview only")
        }
        connect.visibility = if (status == TouchGamepadStatus.Ready || status == TouchGamepadStatus.Denied) View.VISIBLE else View.GONE
        updateInvites()
        val now = SystemClock.uptimeMillis()
        if (status is TouchGamepadStatus.Active && now - heartbeat >= 250L) {
            input.send(state)
            heartbeat = now
        }
    }

    private fun updateInvites() {
        val pending = admin?.pending().orEmpty()
        if (pending == invites) return
        invites = pending
        inviteStrip.removeAllViews()
        if (pending.isEmpty()) return
        inviteStrip.addView(label(tr("协同输入请求 · 请确认设备", "Controller requests · Verify the device"), 13f))
        pending.forEach { invite ->
            val label = invite.displayName.replace(Regex(""" \[ID ([0-9a-f]{12})]$"""), "\nID: \$1")
            inviteStrip.addView(chip(tr("允许 $label", "Allow $label")) {
                admin?.approve(invite)
            })
        }
    }

    private fun layoutName() = if (classic) tr("经典布局", "Classic layout") else tr("现代布局", "Modern layout")

    private fun rebuild() {
        layout.text = layoutName()
        controlDeck.removeAllViews()
        controls.clear()
        controlDeck.addView(linear(LinearLayout.HORIZONTAL).apply {
            addView(trigger("LT", true), weight(46))
            addView(button("LB", 4), weight(46))
            addView(button(tr("查看", "View"), 6), weight(46))
            addView(button(tr("菜单", "Menu"), 7), weight(46))
            addView(button("RB", 5), weight(46))
            addView(trigger("RT", false), weight(46))
        })
        controlDeck.addView(linear(LinearLayout.HORIZONTAL).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (classic) {
                addView(dpad(), weight(112))
                addView(sticks(), weight(130))
                addView(face(), weight(130))
            } else {
                addView(linear(LinearLayout.VERTICAL).apply {
                    gravity = Gravity.CENTER
                    addView(stick(true), LinearLayout.LayoutParams(dp(84), dp(84)))
                    addView(dpad(), LinearLayout.LayoutParams(-1, dp(112)))
                }, weight(219))
                addView(linear(LinearLayout.VERTICAL).apply {
                    gravity = Gravity.CENTER
                    addView(face(), LinearLayout.LayoutParams(-1, -2))
                    addView(stick(false), LinearLayout.LayoutParams(dp(84), dp(84)))
                }, weight(219))
            }
        })
        controlDeck.addView(linear(LinearLayout.HORIZONTAL).apply {
            addView(button("L3", 8), weight(43))
            addView(button("R3", 9), weight(43))
        })
    }

    private fun sticks() = linear(LinearLayout.VERTICAL).apply {
        gravity = Gravity.CENTER
        addView(stick(true), LinearLayout.LayoutParams(-1, dp(67)))
        addView(stick(false), LinearLayout.LayoutParams(-1, dp(67)))
    }

    private fun dpad() = control(tr("方向键", "Directional pad"), PadPaint.DPAD) { down, x, y ->
        val mask = if (!down) 0 else
            (if (y < -.25f) 1 shl 10 else if (y > .25f) 1 shl 12 else 0) or
                (if (x < -.25f) 1 shl 13 else if (x > .25f) 1 shl 11 else 0)
        change(state.copy(buttons = (state.buttons and (0xf shl 10).inv()) or mask))
    }.apply { minimumHeight = dp(112) }
    private fun face() = cross(arrayOf("Y", "X", "B", "A"), intArrayOf(3, 2, 1, 0))
    private fun cross(labels: Array<String>, bits: IntArray) = linear(LinearLayout.VERTICAL).apply {
        listOf(intArrayOf(-1, 0, -1), intArrayOf(1, -1, 2), intArrayOf(-1, 3, -1)).forEach { row ->
            addView(linear(LinearLayout.HORIZONTAL).apply {
                row.forEach { i ->
                    addView(if (i < 0) View(owner) else button(labels[i], bits[i]), weight(43))
                }
            }, LinearLayout.LayoutParams(-1, dp(43)))
        }
    }

    private fun button(name: String, bit: Int): PadTouchView {
        val mask = 1 shl bit
        return control(name, PadPaint.BUTTON) { down, _, _ ->
            change(state.copy(buttons = if (down) state.buttons or mask else state.buttons and mask.inv()))
        }
    }

    private fun stick(left: Boolean) = control(if (left) tr("左摇杆", "Left stick") else tr("右摇杆", "Right stick"),
        PadPaint.STICK) { down, x, y ->
        val vector = if (down) touchGamepadAxis(x, y) else 0 to 0
        change(if (left) state.copy(lx = vector.first, ly = vector.second) else state.copy(rx = vector.first, ry = vector.second))
    }

    private fun trigger(name: String, left: Boolean) = control(name, PadPaint.TRIGGER) { down, _, y ->
        val strength = if (down) ((1f - y) * 127.5f).toInt().coerceIn(0, 255) else 0
        change(if (left) state.copy(lt = strength) else state.copy(rt = strength))
    }

    private fun control(name: String, paint: PadPaint, action: (Boolean, Float, Float) -> Unit) =
        PadTouchView(owner, name, paint, action).also(controls::add)

    private fun focused() = window?.decorView?.hasWindowFocus() == true

    private fun change(next: TouchGamepadState) {
        if (next == state) return
        state = next
        if (focused() && !clearing) {
            input.send(next)
            heartbeat = SystemClock.uptimeMillis()
        }
    }

    private fun releaseControls() {
        clearing = true
        controls.forEach { it.release() }
        clearing = false
        state = TouchGamepadState()
        input.send(state)
    }

    private fun linear(direction: Int) = LinearLayout(owner).apply {
        orientation = direction
        isMotionEventSplittingEnabled = true
    }
    private fun weight(height: Int) = LinearLayout.LayoutParams(0, dp(height), 1f).apply {
        marginStart = dp(1)
        marginEnd = dp(1)
    }
    private fun label(value: String, sp: Float) = TextView(owner).apply {
        text = value
        textSize = sp
        setTextColor(Color.WHITE)
    }
    private fun chip(name: String, action: () -> Unit) = label(name, 13f).apply {
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        setPadding(dp(8), 0, dp(8), 0)
        background = bg(0xff263652.toInt(), 0xff4d678d.toInt(), 15)
        isFocusable = true
        setOnClickListener { action() }
    }
    private fun bg(fill: Int, stroke: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill)
        setStroke(dp(1), stroke)
        cornerRadius = dp(radius).toFloat()
    }
}

private enum class PadPaint { BUTTON, STICK, TRIGGER, DPAD }

private class PadTouchView(
    context: Activity,
    private val name: String,
    private val style: PadPaint,
    private val action: (Boolean, Float, Float) -> Unit,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pointer = -1
    private var x = 0f
    private var y = 0f

    init {
        contentDescription = name
        isFocusable = true
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val r = minOf(w, h) * .45f
        paint.color = if (pointer == -1) 0xff293b59.toInt() else 0xff496faa.toInt()
        if (style == PadPaint.BUTTON) canvas.drawCircle(w / 2f, h / 2f, r, paint)
        else if (style == PadPaint.DPAD) {
            val cx = w / 2f
            val cy = h / 2f
            canvas.drawRoundRect(cx - r * .32f, cy - r, cx + r * .32f, cy + r, r * .19f, r * .19f, paint)
            canvas.drawRoundRect(cx - r, cy - r * .32f, cx + r, cy + r * .32f, r * .19f, r * .19f, paint)
        } else canvas.drawRoundRect(2f, 2f, w - 2f, h - 2f, r, r, paint)
        if (style == PadPaint.STICK) {
            paint.color = 0xff9ac5ff.toInt()
            canvas.drawCircle(w / 2f + x * r * .75f, h / 2f + y * r * .75f, r * .33f, paint)
        } else if (style == PadPaint.DPAD) {
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = r * .40f
            paint.color = Color.WHITE
            val center = h / 2f - (paint.ascent() + paint.descent()) / 2f
            canvas.drawText("↑", w / 2f, center - r * .64f, paint)
            canvas.drawText("↓", w / 2f, center + r * .64f, paint)
            canvas.drawText("←", w / 2f - r * .63f, center, paint)
            canvas.drawText("→", w / 2f + r * .63f, center, paint)
        } else {
            paint.color = Color.WHITE
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = h * .32f
            canvas.drawText(name, w / 2f, h / 2f - (paint.ascent() + paint.descent()) / 2f, paint)
        }
        if (isFocused) {
            paint.color = 0xffa1caff.toInt()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3f
            canvas.drawCircle(w / 2f, h / 2f, r, paint)
            paint.style = Paint.Style.FILL
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> if (pointer == -1) {
                pointer = event.getPointerId(event.actionIndex)
                parent?.requestDisallowInterceptTouchEvent(true)
                move(event.getX(event.actionIndex), event.getY(event.actionIndex))
            }
            MotionEvent.ACTION_MOVE -> event.findPointerIndex(pointer).takeIf { it >= 0 }?.let {
                move(event.getX(it), event.getY(it))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (event.getPointerId(event.actionIndex) == pointer) release()
            MotionEvent.ACTION_CANCEL -> release()
        }
        return true
    }

    private fun move(atX: Float, atY: Float) {
        x = (atX / width.coerceAtLeast(1) * 2f - 1f).coerceIn(-1f, 1f)
        y = (atY / height.coerceAtLeast(1) * 2f - 1f).coerceIn(-1f, 1f)
        action(true, x, y)
        invalidate()
    }

    fun release() {
        if (pointer == -1) return
        pointer = -1
        x = 0f
        y = 0f
        action(false, 0f, 0f)
        invalidate()
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (pointer == -1 && (style == PadPaint.BUTTON || style == PadPaint.TRIGGER)) {
            action(true, 0f, 0f)
            action(false, 0f, 0f)
        }
        return true
    }
}
