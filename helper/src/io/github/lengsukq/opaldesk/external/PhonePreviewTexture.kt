package io.github.lengsukq.opaldesk.external

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Matrix
import android.graphics.RectF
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
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal enum class PhonePreviewPhase { CONNECTING, LIVE, UNAVAILABLE }
internal data class PhonePreviewState(val phase: PhonePreviewPhase, val output: PhoneOutputSize? = null)

/** No network, encoder or audio: this is a local output consumer owned only by the visible page. */
internal class PhonePreviewTexture(
    context: Context,
    private val target: PhonePreviewTarget,
    private val recreateOnResize: () -> Unit,
    private val state: (PhonePreviewState) -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private val main = Handler(Looper.getMainLooper())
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
    private val heartbeat = Runnable { poll() }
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

    private fun allowedNow(): Boolean = !disposed && isAttachedToWindow && hasWindowFocus() &&
        windowVisibility == View.VISIBLE && display?.displayId == Display.DEFAULT_DISPLAY &&
        keyguard?.let { !it.isKeyguardLocked && !it.isDeviceLocked } == true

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
                        send = { op.touch(opened,it) },
                        recycle = MotionEvent::recycle,
                        onFailure = { main.post { if (epoch == generation) failAt("input_rejected") } },
                    ))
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
        if (!allowedNow()) { failed(); return }
        val generation = epoch
        outputWorker.execute {
            val phase = op.status(opened)
            main.post {
                if (generation != epoch) return@post
                if (!allowedNow() || phase !in PhoneOutputPreviewPort.WAITING..PhoneOutputPreviewPort.READY ||
                    (!live && SystemClock.elapsedRealtime() - started > FIRST_FRAME_TIMEOUT_MS)) {
                    failAt("lease_ended_or_not_ready")
                } else {
                    backendReady = phase == PhoneOutputPreviewPort.READY
                    if (live && !backendReady) failed()
                    else { publishFirstFrame(); main.postDelayed(heartbeat,HEARTBEAT_MS) }
                }
            }
        }
    }

    private fun fitViewport() {
        touch?.cancel()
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
            main.removeCallbacks(firstFrameDeadline)
            Log.i("PhoneOutputPreview", "first_frame_ready")
            state(PhonePreviewState(PhonePreviewPhase.LIVE,lease?.size))
        }
    }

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
        val accepted = super.onFilterTouchEventForSecurity(event)
        // Android drops obscured UP before onTouchEvent; don't leave the accepted DOWN held.
        if (!accepted) touch?.cancel()
        return accepted
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) && !event.isFromSource(InputDevice.SOURCE_STYLUS))
            return super.onTouchEvent(event)
        if (live && allowedNow()) touch?.handle(event,viewport)
        else if (live) failed()
        return true
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && !disposed && started != 0L) failAt("window_focus_lost")
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!disposed && !listenForOff) {
            context.registerReceiver(screenOff,IntentFilter(Intent.ACTION_SCREEN_OFF))
            listenForOff = true
        }
    }

    override fun onDetachedFromWindow() {
        if (listenForOff) {
            context.unregisterReceiver(screenOff)
            listenForOff = false
        }
        dispose()
        super.onDetachedFromWindow()
    }

    private fun closeLease() {
        epoch++
        main.removeCallbacks(heartbeat)
        main.removeCallbacks(firstFrameDeadline)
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
        const val FIRST_FRAME_TIMEOUT_MS = 8_000L
    }
}
