package io.github.lengsukq.opaldesk.compositor

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.PixelCopy
import android.view.Surface
import android.view.TextureView
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Lightweight registry of mounted live [TextureView]s so Mission Control / Exposé can capture
 * real-time window previews on the UI thread without daemon snapshot IPC.
 */
object LiveWindowPreviewRegistry {
    private const val MAX_PREVIEW_CACHE_KB = 12 * 1024 // 12 MiB cap for Android 17 MemoryLimiter safety
    const val RESIZE_BRIDGE_MAX_LONG_EDGE = 768
    private const val STAGE_MOTION_CACHE_KB = 6 * 1024
    private val liveViews = ConcurrentHashMap<Int, WeakReference<TextureView>>()
    private val liveContainers = ConcurrentHashMap<Int, WeakReference<WindowSurfaceContainerView>>()
    private class RenderedTexture(view: TextureView, val generation: Long, val frames: AtomicLong?,
        val refresh: (suspend (CompositorWindow, SurfaceFitOwner, () -> Boolean) -> Boolean)?) :
        WeakReference<TextureView>(view)
    private val renderedTextures = ConcurrentHashMap<Int, RenderedTexture>()
    // Main-thread owned: never queue multiple GPU preview readbacks.
    private var previewCopyInFlight = false
    private val previewHandler by lazy { Handler(Looper.getMainLooper()) }
    private data class CachedPreview(val bitmap: Bitmap, val generation: Long, val stamp: StagePreviewStamp? = null)
    private class PreviewCache(maxKilobytes: Int) : LruCache<Int, CachedPreview>(maxKilobytes) {
        override fun sizeOf(key: Int, value: CachedPreview): Int = (value.bitmap.allocationByteCount / 1024).coerceAtLeast(1)
    }
    private val cachedPreviews = PreviewCache(MAX_PREVIEW_CACHE_KB)
    private val stageMotionPreviews = PreviewCache(STAGE_MOTION_CACHE_KB)
    private var stageWatch: StageFrameWatch? = null

    internal fun watchStageFrames(generation: Long, ids: Set<Int>): StageFrameWatch {
        val baseline = ids.mapNotNull { id ->
            liveViews[id]?.get()?.surfaceTexture?.let { id to StageProducerFrame(it, it.timestamp) }
        }.toMap()
        return StageFrameWatch(generation, ids, baseline).also { stageWatch = it }
    }

    internal fun endStageWatch(watch: StageFrameWatch) {
        if (stageWatch === watch) stageWatch = null
    }

    internal fun recordStageFrame(window: CompositorWindow, generation: Long, view: TextureView, texture: SurfaceTexture) {
        val watch = stageWatch ?: return
        if (!watch.observes(window.windowId, generation) || liveViews[window.windowId]?.get() !== view ||
            view.surfaceTexture !== texture) return
        val frame = StageFrameIdentity.active(window) ?: return
        watch.record(frame, generation, StageProducerFrame(texture, texture.timestamp))
    }

    internal fun hasStageFrame(watch: StageFrameWatch, window: CompositorWindow, generation: Long): Boolean {
        if (stageWatch !== watch || !hasRenderedSurface(window.windowId)) return false
        val texture = liveViews[window.windowId]?.get()?.surfaceTexture ?: return false
        return StageFrameIdentity.active(window)?.let { watch.contains(it, generation, texture) } == true
    }

    private fun cachePreview(windowId: Int, bitmap: Bitmap, generation: Long, stamp: StagePreviewStamp? = null) {
        cachedPreviews.put(windowId, CachedPreview(bitmap, generation, stamp))
    }

    internal fun stageMotionPreview(windowId: Int, generation: Long): Bitmap? {
        fun matching(entry: CachedPreview?) =
            entry?.takeIf { it.generation == generation && !it.bitmap.isRecycled }?.bitmap
        return matching(stageMotionPreviews.get(windowId)) ?: matching(cachedPreviews.get(windowId))
    }

    /** One optional copy on a switch, never part of the recurring rail sampler. */
    internal suspend fun captureStageMotionPreview(windowId: Int) {
        readPassivePreview(windowId, StageSwitchMotionPolicy.MOTION_LONG_EDGE_PX,
            reuseStageFrame = false, motionCopy = true)
    }

    /** Read on the renderer thread. A logical fullscreen frame alone is not a hit-test grant. */
    internal fun isExactInputSurface(windowId: Int, displayId: Int, bounds: io.github.lengsukq.opaldesk.protocol.WindowRect): Boolean {
        val view = liveViews[windowId]?.get() ?: return false
        val width = bounds.width; val height = bounds.height
        if (!hasRenderedSurface(windowId) || !view.isAttachedToWindow || !view.isShown ||
            view.display?.displayId != displayId || view.width != width || view.height != height ||
            !view.matrix.isIdentity || !view.getTransform(android.graphics.Matrix()).isIdentity) return false
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val visible = android.graphics.Rect()
        return location[0] == bounds.left && location[1] == bounds.top && view.getGlobalVisibleRect(visible) &&
            visible.width() == width && visible.height() == height
    }

    fun register(windowId: Int, view: TextureView) {
        liveViews[windowId] = WeakReference(view)
    }

    fun unregister(windowId: Int, view: TextureView) {
        val current = liveViews[windowId]?.get()
        if (current == null || current === view) {
            liveViews.remove(windowId)
        }
        if (renderedTextures[windowId]?.get() === view) {
            renderedTextures.remove(windowId)
            io.github.lengsukq.opaldesk.automation.McpTraceHooks.surface(windowId, "detached")
        }
    }

    /** Updated only after a real buffer arrives, not merely when a Surface is attached. */
    fun markRendered(windowId: Int, view: TextureView) = markRendered(windowId, view, 0L)

    internal fun markRendered(windowId: Int, view: TextureView, generation: Long, frames: AtomicLong? = null,
        refresh: (suspend (CompositorWindow, SurfaceFitOwner, () -> Boolean) -> Boolean)? = null) {
        if (liveViews[windowId]?.get() === view) {
            val first = io.github.lengsukq.opaldesk.automation.McpTraceHooks.enabled() &&
                renderedTextures[windowId]?.get() !== view
            renderedTextures[windowId] = RenderedTexture(view, generation, frames, refresh)
            if (first) io.github.lengsukq.opaldesk.automation.McpTraceHooks.surface(windowId, "first_frame")
        }
    }

    /** Refresh the mounted producer after the native fit has returned its authoritative dimensions. */
    internal suspend fun refreshCommittedSurface(window: CompositorWindow, generation: Long, owner: SurfaceFitOwner): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 34) return false
        check(Looper.myLooper() == Looper.getMainLooper())
        val mounted = renderedTextures[window.windowId] ?: return false
        val view = mounted.get() as? FixedBufferTextureView ?: return false
        val refresh = mounted.refresh ?: return false
        if (mounted.generation != generation || liveViews[window.windowId]?.get() !== view ||
            !view.isAttachedToWindow) return false
        val texture = view.surfaceTexture ?: return false
        val caller = currentCoroutineContext()[Job]
        if (caller?.isActive == false) return false
        val size = view.beginSurfaceRefresh(window.contentWidth, window.contentHeight) ?: return false
        return try {
            // A queued operation may still be cancelled. Once issued, however, the consumer
            // must retain the committed size until the synchronous producer reattach completes.
            val ok = withContext(NonCancellable) { refresh(window, owner) { caller?.isActive != false } }
            OpalLogStore.i("DisplayDiag", "surface_refresh wid=${window.windowId} display=${window.displayId} " +
                "content=${size.first}x${size.second}@${window.contentDpi}dpi accepted=$ok")
            ok
        } finally {
            val latest = BridgeClient.sceneFlow.value.windows.firstOrNull {
                MultitaskSurfaceRefreshPolicy.sameSurface(window, it)
            }
            view.endSurfaceRefresh(size, latest?.takeIf { view.surfaceTexture === texture &&
                liveViews[window.windowId]?.get() === view && renderedTextures[window.windowId] === mounted }?.let {
                it.contentWidth to it.contentHeight
            })
        }
    }

    /** Use only for replay confirmation. A restarted daemon may reuse the previous renderer's window IDs. */
    internal fun renderedGeneration(windowId: Int): Long {
        val stamp = renderedTextures[windowId] ?: return 0L
        return if (hasRenderedSurface(windowId) && renderedTextures[windowId] === stamp) stamp.generation else 0L
    }

    internal fun gamepadTexture(windowId: Int, generation: Long): FixedBufferTextureView? {
        val rendered = renderedTextures[windowId] ?: return null
        if (rendered.generation != generation || !hasRenderedSurface(windowId)) return null
        return (rendered.get() as? FixedBufferTextureView)?.takeIf { it.isShown && it.isAttachedToWindow }
    }

    fun hasRenderedSurface(windowId: Int): Boolean {
        val view = liveViews[windowId]?.get() ?: return false
        return view.isAvailable && renderedTextures[windowId]?.get() === view &&
            liveContainers[windowId]?.get()?.resizeBridgeBitmap == null
    }

    internal fun registerContainer(windowId: Int, container: WindowSurfaceContainerView) {
        liveContainers[windowId] = WeakReference(container)
    }

    internal fun unregisterContainer(windowId: Int, container: WindowSurfaceContainerView) {
        val current = liveContainers[windowId]?.get()
        if (current == null || current === container) {
            liveContainers.remove(windowId)
        }
    }

    /**
     * Arm the overlay before resize without waiting for HWUI on the main thread.
     * Reuse the existing freeze frame during a resize, or a preview from this
     * renderer generation. With no preview, keep the live surface visible.
     */
    fun armCachedResizeBridge(windowId: Int, preserveAspect: Boolean = false): Boolean {
        val container = liveContainers[windowId]?.get() ?: return false
        val bmp = frozenFrame(windowId) ?: cachedResizeFrame(windowId)
        if (bmp != null && !bmp.isRecycled) {
            container.showResizeBridgeSync(bmp, preserveAspect = preserveAspect ||
                (container.resizeBridgeBitmap != null && container.resizeBridgePreserveAspect))
            OpalLogStore.i(
                "ResizeBridge",
                "showSync wid=$windowId view=${container.width}x${container.height} bmp=${bmp.width}x${bmp.height}",
            )
            return true
        }
        return false
    }

    private fun cachedResizeFrame(windowId: Int): Bitmap? {
        val rendered = renderedTextures[windowId] ?: return null
        val view = liveViews[windowId]?.get() ?: return null
        if (rendered.get() !== view) return null
        return cachedPreviews.get(windowId)?.takeIf {
            it.generation == rendered.generation && !it.bitmap.isRecycled
        }?.bitmap
    }

    /** Asynchronous GPU readback avoids blocking the main thread before a cold app preparation. */
    internal suspend fun armMultitaskResizeBridge(windowId: Int): Boolean {
        val container = liveContainers[windowId]?.get() ?: return false
        val frame = capturePassivePreview(windowId, RESIZE_BRIDGE_MAX_LONG_EDGE) ?: return false
        if (liveContainers[windowId]?.get() !== container || frame.isRecycled) return false
        container.showResizeBridgeSync(frame, preserveAspect = true)
        return true
    }

    internal fun clearUnusedMultitaskResizeBridge(windowId: Int) {
        liveContainers[windowId]?.get()?.fadeOutResizeBridge(ResizeBridgePolicy.FADE_OUT_MS)
    }

    /** Must be called on the Android main thread (uses [TextureView.getBitmap]). */
    fun captureLivePreview(windowId: Int, maxLongEdge: Int = 540): Bitmap? {
        // Do not read intermediate SurfaceFlinger buffers during a native resize.
        val fresh = frozenFrame(windowId) ?: captureFresh(windowId, maxLongEdge)
        if (fresh != null) {
            cachePreview(windowId, fresh, renderedTextures[windowId]?.generation ?: 0L)
            return fresh
        }
        return getCachedPreview(windowId)
    }

    /** Passive previews must never synchronously wait for HWUI on the UI thread. */
    suspend fun capturePassivePreview(windowId: Int, maxLongEdge: Int = 540): Bitmap? =
        readPassivePreview(windowId, maxLongEdge, reuseStageFrame = false)

    internal suspend fun captureStagePreview(windowId: Int): Bitmap? =
        readPassivePreview(windowId, StagePreviewSamplingPolicy.LONG_EDGE_PX, reuseStageFrame = true)

    private suspend fun readPassivePreview(
        windowId: Int, maxLongEdge: Int, reuseStageFrame: Boolean, motionCopy: Boolean = false,
    ): Bitmap? {
        check(Looper.myLooper() == Looper.getMainLooper())
        fun fallback() = if (motionCopy) null else getCachedPreview(windowId)
        if (!motionCopy) frozenFrame(windowId)?.let { return it }
        val view = liveViews[windowId]?.get() ?: return fallback()
        if (previewCopyInFlight || !hasRenderedSurface(windowId) ||
            view.width <= 0 || view.height <= 0) return fallback()
        val texture = view.surfaceTexture ?: return fallback()
        val mount = renderedTextures[windowId] ?: return fallback()
        val scale = (maxLongEdge.toFloat() / maxOf(view.width, view.height)).coerceAtMost(1f)
        val width = (view.width * scale).toInt().coerceAtLeast(1)
        val height = (view.height * scale).toInt().coerceAtLeast(1)
        // Reuse the surface callback counter, never timestamp a new frame on the UI thread.
        // Sample before queuing PixelCopy: a frame arriving in flight must stay eligible.
        val stamp = if (reuseStageFrame) mount.frames?.let { frames ->
            val number = frames.get()
            val cached = cachedPreviews.get(windowId)
            if (cached?.stamp?.matches(mount, number, width, height) == true && !cached.bitmap.isRecycled) {
                return cached.bitmap
            }
            StagePreviewStamp(mount, number, width, height)
        } else null
        val result = withTimeoutOrNull(500L) {
            suspendCancellableCoroutine<Bitmap?> { continuation ->
                val surface = try { Surface(texture) } catch (_: RuntimeException) {
                    continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                val bitmap = try { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }
                catch (_: RuntimeException) {
                    surface.release()
                    continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                previewCopyInFlight = true
                try {
                    PixelCopy.request(surface, bitmap, { code ->
                        surface.release()
                        previewCopyInFlight = false
                        val valid = code == PixelCopy.SUCCESS && liveViews[windowId]?.get() === view &&
                            view.surfaceTexture === texture && renderedTextures[windowId] === mount &&
                            hasRenderedSurface(windowId)
                        if (valid && continuation.isActive) {
                            if (motionCopy) stageMotionPreviews.put(windowId, CachedPreview(bitmap, mount.generation))
                            else cachePreview(windowId, bitmap, mount.generation, stamp)
                            continuation.resume(bitmap)
                        } else {
                            bitmap.recycle()
                            if (continuation.isActive) continuation.resume(null)
                        }
                    }, previewHandler)
                } catch (_: RuntimeException) {
                    previewCopyInFlight = false
                    surface.release()
                    bitmap.recycle()
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
        return result ?: fallback()
    }

    /** User screenshots are not stored in the thumbnail LRU. */
    internal fun captureFreshAutomationFrame(windowId: Int, maxLongEdge: Int): Bitmap? =
        if (hasRenderedSurface(windowId)) captureFresh(windowId, maxLongEdge) else null

    fun captureScreenshot(windowId: Int, maxLongEdge: Int): Bitmap? =
        captureFresh(windowId, maxLongEdge) ?: frozenFrame(windowId) ?: getCachedPreview(windowId)

    /** Motion snapshots never replace the normal preview cache or the resize overlay frame. */
    fun captureAnimationPreview(windowId: Int, maxLongEdge: Int = 540): Bitmap? =
        frozenFrame(windowId) ?: captureFresh(windowId, maxLongEdge) ?: getCachedPreview(windowId)

    private fun frozenFrame(windowId: Int): Bitmap? =
        liveContainers[windowId]?.get()?.resizeBridgeBitmap?.takeUnless { it.isRecycled }

    private fun captureFresh(windowId: Int, maxLongEdge: Int): Bitmap? {
        val view = liveViews[windowId]?.get() ?: return null
        if (!view.isAvailable || view.width <= 0 || view.height <= 0) return null
        return captureBitmap(view, maxLongEdge)
    }

    fun getCachedPreview(windowId: Int): Bitmap? {
        val bmp = cachedPreviews.get(windowId)?.bitmap
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    fun evict(windowId: Int) {
        liveViews.remove(windowId)
        renderedTextures.remove(windowId)
        liveContainers.remove(windowId)
        cachedPreviews.remove(windowId)
        stageMotionPreviews.remove(windowId)
    }

    fun prunePreviews(existingIds: Set<Int>) {
        cachedPreviews.snapshot().keys.filterNot { it in existingIds }.forEach { cachedPreviews.remove(it) }
        stageMotionPreviews.snapshot().keys.filterNot { it in existingIds }.forEach { stageMotionPreviews.remove(it) }
    }

    fun trimMemory(clearAll: Boolean) {
        stageMotionPreviews.evictAll()
        if (clearAll) {
            cachedPreviews.evictAll()
        } else {
            cachedPreviews.trimToSize(MAX_PREVIEW_CACHE_KB / 2)
        }
    }

    private fun captureBitmap(view: TextureView, maxLongEdge: Int): Bitmap? {
        val vw = view.width.coerceAtLeast(1)
        val vh = view.height.coerceAtLeast(1)
        val scale = (maxLongEdge.toFloat() / maxOf(vw, vh).toFloat()).coerceAtMost(1f)
        val bw = (vw * scale).toInt().coerceAtLeast(64)
        val bh = (vh * scale).toInt().coerceAtLeast(64)
        return try {
            view.getBitmap(bw, bh)?.takeUnless { it.isRecycled }
        } catch (_: Throwable) {
            null
        }
    }
}
