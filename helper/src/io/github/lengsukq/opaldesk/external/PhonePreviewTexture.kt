package io.github.lengsukq.opaldesk.external

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Matrix
import android.graphics.RectF
import android.hardware.input.InputManager
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import io.github.lengsukq.opaldesk.BridgeClient
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal enum class PhonePreviewPhase { CONNECTING, LIVE, UNAVAILABLE }
internal data class PhonePreviewState(val phase: PhonePreviewPhase, val output: PhoneOutputSize? = null,
    val mouseAvailable: Boolean = false, val outputFocused: Boolean = false)

/** No network, encoder or audio: this is a local output consumer owned only by the visible page. */
internal class PhonePreviewTexture(
    context: Context,
    private val target: PhonePreviewTarget,
    private val recreateOnResize: () -> Unit,
    private val state: (PhonePreviewState) -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private val main = Handler(Looper.getMainLooper())
    private val mouse = StandalonePreviewClick()
    @Volatile private var mouseEpoch = 0L
    private val inputManager = context.getSystemService(InputManager::class.java)
    private val devices = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) = Unit
        override fun onInputDeviceChanged(id: Int) { if (mouse.belongsTo(id)) cancelMouse() }
        override fun onInputDeviceRemoved(id: Int) { if (mouse.belongsTo(id)) cancelMouse() }
    }
    private var epoch = 0L
    private var disposed = false
    private val port = PhoneOutputPreviewPort.connect()
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private var lease: PhonePreviewLease? = null
    private var touch: PhonePreviewTouch? = null
    private var viewport: PhonePreviewGeometry? = null
    private var frameLatched = false
    private var backendReady = false
    private var live = false
    private var remoteFocusConfirmed = false
    @Volatile private var focusVersion = 0L
    @Volatile private var inputFocusAllowed = false
    @Volatile private var lastProofMs = 0L
    private val heartbeat = Runnable { poll() }
    private val proofWatchdog = object : Runnable {
        override fun run() {
            if (!live || disposed) return
            if (!visibleAllowed() || !proofFresh()) failAt("focus_proof_expired")
            else main.postDelayed(this,HEARTBEAT_MS)
        }
    }
    private val firstFrameDeadline = Runnable { if (!live && !disposed) failAt("first_frame_timeout") }
    private var started = 0L
    private var expectedFrame: PhoneOutputFrame? = null
    private var surfaceLayout: PhoneOutputSize? = null
    private var listenForOff = false
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) failed()
        }
    }

    init {
        filterTouchesWhenObscured = true
        isOpaque = false // Unused pixels show our black background, never the remote controls.
        surfaceTextureListener = this
    }

    private fun proofFresh(): Boolean = lastProofMs > 0L &&
        SystemClock.elapsedRealtime() - lastProofMs <= PROOF_TIMEOUT_MS

    private fun visibleAllowed(): Boolean = !disposed && isAttachedToWindow && isShown &&
        findViewTreeLifecycleOwner()?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true &&
        windowVisibility == View.VISIBLE && display?.displayId == Display.DEFAULT_DISPLAY &&
        keyguard?.let { !it.isKeyguardLocked && !it.isDeviceLocked } == true

    private fun allowedNow(): Boolean = visibleAllowed() && (hasWindowFocus() || remoteFocusConfirmed)

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        val op = port
        if (!allowedNow() || op == null) { failAt("surface_or_authority_unavailable"); return }
        val generation = ++epoch
        surfaceLayout = PhoneOutputSize(width,height)
        started = SystemClock.elapsedRealtime()
        main.postDelayed(firstFrameDeadline,FIRST_FRAME_TIMEOUT_MS)
        outputWorker.execute {
            val frame = op.geometry(target)
            main.post {
                if (generation != epoch) return@post
                if (!allowedNow() || frame == null) { failAt("geometry_unavailable"); return@post }
                expectedFrame = frame
                setBufferSize(texture,frame)
                openSurface(op,frame,texture,generation)
            }
        }
    }

    private fun openSurface(
        op: PhoneOutputPreviewPort, frame: PhoneOutputFrame, texture: SurfaceTexture, generation: Long,
    ) {
        val surface = Surface(texture)
        outputWorker.execute {
            val opened = try { op.open(target,surface) } finally { surface.release() }
            main.post {
                if (generation != epoch || !allowedNow() || opened?.frame != frame) {
                    if (opened != null) outputWorker.execute { op.stop(opened) }
                    if (generation == epoch) failAt("lease_unavailable")
                } else {
                    lease = opened
                    fitViewport()
                    touch = PhonePreviewTouch(PreviewInputQueue(
                        execute = { BridgeClient.inputExec.execute(it) },
                        send = { sample ->
                            val action = sample.motion.actionMasked
                            val terminal = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL ||
                                action == MotionEvent.ACTION_POINTER_UP
                            if (sample.mouseEpoch != null && (sample.mouseEpoch != mouseEpoch ||
                                    !WorkspacePeripheralAccess.followsWorkspace())) {
                                // If DOWN was already accepted, cancel its contact instead of turning a
                                // queued physical UP into a click after the user chose the phone.
                                if (terminal) {
                                    sample.motion.action = MotionEvent.ACTION_CANCEL
                                    op.touch(opened,sample.motion)
                                } else true
                            } else when (PreviewFocusInputGate.decide(sample.generation,focusVersion,inputFocusAllowed && proofFresh(),
                                terminal,action == MotionEvent.ACTION_MOVE)) {
                                PreviewFocusInputGate.Decision.SEND -> op.touch(opened,sample.motion)
                                PreviewFocusInputGate.Decision.DROP_MOVE -> true
                                PreviewFocusInputGate.Decision.REJECT -> false
                            }
                        },
                        recycle = { it.motion.recycle() },
                        onFailure = { main.post { if (epoch == generation) failAt("input_rejected") } },
                    ), { focusVersion })
                    main.post(heartbeat)
                }
            }
        }
    }

    private fun setBufferSize(texture: SurfaceTexture, frame: PhoneOutputFrame) {
        val buffer = frame.size.localBuffer()
        texture.setDefaultBufferSize(buffer.width,buffer.height)
    }

    private fun poll() {
        val opened = lease ?: return
        val op = port ?: return
        if (!visibleAllowed()) { failed(); return }
        if (mouse.held && !workspaceMouseAllowed()) cancelMouse()
        val generation = epoch
        val queriedFocus = focusVersion
        outputWorker.execute {
            val status = op.status(opened)
            main.post {
                if (generation != epoch || queriedFocus != focusVersion) return@post
                remoteFocusConfirmed = status.outputFocused
                val phase = status.phase
                if (!allowedNow() || phase !in PhoneOutputPreviewPort.WAITING..PhoneOutputPreviewPort.READY ||
                    (!live && SystemClock.elapsedRealtime() - started > FIRST_FRAME_TIMEOUT_MS)) {
                    failAt("lease_ended_or_not_ready")
                } else {
                    lastProofMs = SystemClock.elapsedRealtime()
                    backendReady = phase == PhoneOutputPreviewPort.READY
                    inputFocusAllowed = live && backendReady && allowedNow()
                    if (live && !backendReady) failed()
                    else {
                        publishFirstFrame()
                        if (live) publishLiveState()
                        main.removeCallbacks(heartbeat)
                        main.postDelayed(heartbeat,HEARTBEAT_MS)
                    }
                }
            }
        }
    }

    private fun fitViewport() {
        resetContacts()
        viewport = PhonePreviewGeometry.fit(width,height,lease?.size)
        val fit = viewport ?: return
        setTransform(Matrix().apply {
            setRectToRect(RectF(0f,0f,width.toFloat(),height.toFloat()),
                RectF(fit.left,fit.top,fit.right,fit.bottom),Matrix.ScaleToFit.FILL)
        })
    }

    private fun publishFirstFrame() {
        if (!live && backendReady && frameLatched && viewport != null && allowedNow()) {
            live = true
            inputFocusAllowed = true
            main.removeCallbacks(firstFrameDeadline)
            main.removeCallbacks(proofWatchdog)
            main.postDelayed(proofWatchdog,HEARTBEAT_MS)
            Log.i("PhoneOutputPreview", "first_frame_ready")
            publishLiveState()
        }
    }

    private fun publishLiveState() {
        state(PhonePreviewState(PhonePreviewPhase.LIVE,lease?.size,workspaceMouseAllowed(),remoteFocusConfirmed))
    }

    private fun workspaceMouseAllowed() = target.sourceToken < 0L && WorkspacePeripheralAccess.followsWorkspace()

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
        if (live || disposed || expectedFrame == null || texture.timestamp <= 0L) return
        frameLatched = true
        publishFirstFrame()
    }
    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        if (disposed) return
        val layout = PhoneOutputSize(width,height)
        if (layout != surfaceLayout) {
            // Android resets the buffer to the view size before this callback. Never keep drawing
            // or accepting input against a potentially double-letterboxed previous frame.
            dispose()
            state(PhonePreviewState(PhonePreviewPhase.CONNECTING))
            recreateOnResize()
        } else {
            expectedFrame?.let { setBufferSize(texture,it) }
        }
    }
    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        closeLease()
        if (!disposed) state(PhonePreviewState(PhonePreviewPhase.CONNECTING))
        return true
    }

    override fun onFilterTouchEventForSecurity(event: MotionEvent): Boolean {
        val accepted = super.onFilterTouchEventForSecurity(event) &&
            (event.flags and MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) == 0
        // Android drops obscured UP before onTouchEvent; don't leave the accepted DOWN held.
        if (!accepted) resetContacts()
        return accepted
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE) && event.pointerCount > 0 &&
            event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE) {
            if (target.sourceToken < 0L && handleStandaloneMouse(event)) return true
            return super.onTouchEvent(event)
        }
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) && !event.isFromSource(InputDevice.SOURCE_STYLUS))
            return super.onTouchEvent(event)
        // A second source cannot interrupt or finish the other source's contact.
        if (mouse.held) return true
        if (live && allowedNow()) touch?.handle(event,viewport)
        else if (live && visibleAllowed()) {
            // During the short remote-focus proof round trip only allow old contacts to finish.
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL ||
                event.actionMasked == MotionEvent.ACTION_POINTER_UP) touch?.handle(event,viewport)
        } else if (live) failed()
        return true
    }
    private fun handleStandaloneMouse(event: MotionEvent): Boolean {
        val fit = viewport
        val action = event.actionMasked
        val eligible = live && visibleAllowed() && proofFresh() && workspaceMouseAllowed() &&
            WorkspacePeripheralAccess.isExternalMouse(event) && event.pointerCount == 1 &&
            event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE
        val terminal = action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP
        if (eligible && !inputFocusAllowed && !terminal && mouse.belongsTo(event.deviceId)) return true
        val result = mouse.decide(action,event.deviceId,event.downTime,event.buttonState,
            eligible && (inputFocusAllowed || terminal),fit?.contains(event.x,event.y) == true,touch?.hasContact == true)
        return when (result) {
            StandalonePreviewClick.Step.PASS -> false
            StandalonePreviewClick.Step.CONSUME -> true
            StandalonePreviewClick.Step.CANCEL -> { resetContacts(); true }
            StandalonePreviewClick.Step.FORWARD -> { touch?.handle(event,fit,mouseEpoch); true }
        }
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (mouse.belongsTo(event.deviceId) && event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS &&
            event.buttonState != MotionEvent.BUTTON_PRIMARY) {
            cancelMouse()
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    private fun resetContacts() {
        mouseEpoch++
        mouse.reset()
        touch?.cancel()
    }

    private fun cancelMouse() {
        if (mouse.held) resetContacts()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        focusVersion++
        inputFocusAllowed = false
        if (!disposed && started != 0L) {
            remoteFocusConfirmed = false
            if (live) publishLiveState()
            if (!hasFocus && (lease == null || !visibleAllowed())) failAt("window_focus_lost")
            else if (lease != null) {
                // Touching the output may move global focus there. Do not evaluate an older
                // in-flight status from before the focus transition, or permit a new DOWN
                // while the exact output's focus has not been confirmed.
                main.removeCallbacks(heartbeat)
                main.postDelayed(heartbeat,if (hasFocus) 0L else 120L)
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!disposed && !listenForOff) {
            context.registerReceiver(screenOff,IntentFilter(Intent.ACTION_SCREEN_OFF))
            if (target.sourceToken < 0L) inputManager?.registerInputDeviceListener(devices,main)
            listenForOff = true
        }
    }

    override fun onDetachedFromWindow() {
        if (listenForOff) {
            context.unregisterReceiver(screenOff)
            if (target.sourceToken < 0L) inputManager?.unregisterInputDeviceListener(devices)
            listenForOff = false
        }
        dispose()
        super.onDetachedFromWindow()
    }

    private fun closeLease() {
        epoch++
        focusVersion++
        inputFocusAllowed = false
        lastProofMs = 0L
        main.removeCallbacks(proofWatchdog)
        main.removeCallbacks(heartbeat)
        main.removeCallbacks(firstFrameDeadline)
        mouseEpoch++
        mouse.reset()
        touch?.close(); touch = null
        val old = lease
        lease = null; expectedFrame = null; live = false; frameLatched = false; backendReady = false; viewport = null
        if (old != null) outputWorker.execute { port?.stop(old) }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        visibility = View.INVISIBLE
        closeLease()
    }
    private fun failAt(stage: String) {
        if (!disposed) Log.i("PhoneOutputPreview", stage)
        failed()
    }

    private fun failed() {
        if (disposed) return
        dispose()
        state(PhonePreviewState(PhonePreviewPhase.UNAVAILABLE))
    }

    private companion object {
        // Ordered across pages: a retired consumer's delayed OPEN must never replace a newer one.
        // No background thread remains once the hidden page's keep-alive expires.
        val outputWorker = ThreadPoolExecutor(0,1,30L,TimeUnit.SECONDS,LinkedBlockingQueue()) { r ->
            Thread(r,"OpalPhonePreview").apply { isDaemon = true }
        }
        const val HEARTBEAT_MS = 250L
        const val PROOF_TIMEOUT_MS = 1500L
        const val FIRST_FRAME_TIMEOUT_MS = 8_000L
    }
}
