package io.github.lengsukq.opaldesk.diagnostics

import android.app.Activity
import android.app.Application
import android.app.Presentation
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import io.github.lengsukq.opaldesk.DesktopActivity
import io.github.lengsukq.opaldesk.ExternalDesktopActivity
import io.github.lengsukq.opaldesk.MainActivity
import kotlin.random.Random

/** Transition evidence, not a frame profiler or an assertion that Android displayed a frame. */
internal object DisplayStabilityTrace {
    const val TAG = "StabilityDiag"
    enum class Source { CONSOLE, LOCAL_DESKTOP, EXTERNAL_DESKTOP, PRESENTATION, TEXTURE, SURFACE_BIND, MAIN_QUEUE }
    enum class Phase {
        BEFORE_CREATE, BEFORE_RESUME, BEFORE_PAUSE, BEFORE_DESTROY,
        CREATED, STARTED, RESUMED, PAUSED, STOPPED, DESTROYED, FOCUS_GAIN, FOCUS_LOSS,
        DISPLAY_CHANGED, DISPLAY_REMOVED, TEXTURE_AVAILABLE, TEXTURE_DESTROYED, FIRST_FRAME,
        ATTACH_QUEUED, ATTACH_BEGIN, ATTACH_END, ATTACH_STALE,
        DETACH_QUEUED, DETACH_BEGIN, DETACH_END, RELEASE_DEFERRED, RELEASE_END,
        BUFFER_RESIZE_SLOW, MAIN_DISPATCH_DELAY,
    }
    enum class Result { OK, REJECTED, UNKNOWN }
    private val gate = StabilityRateGate()
    private val run = Random.nextInt().toUInt().toString(16) // Never persisted as identity across processes.
    private const val MAIN_PROBE_DELAY_MS = 250L
    private const val MAIN_LATE_MS = 500L
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var mainProbePending = false // Main thread only.

    fun event(source: Source, phase: Phase, display: Int = -1, window: Int = -1, holder: Long = -1L,
              elapsedMs: Long = -1L, queuedMs: Long = -1L, result: Result = Result.UNKNOWN) {
        runCatching {
            val channel = if (source == Source.TEXTURE || source == Source.SURFACE_BIND) StabilityChannel.SURFACE else StabilityChannel.HOST
            val now = SystemClock.uptimeMillis()
            val omitted = gate.take(channel, now) ?: return@runCatching
            // Fixed schema: no editor text, app/device labels, pointer locations or exception messages.
            val thread = if (Looper.myLooper() == Looper.getMainLooper()) "main" else "worker"
            OpalLogStore.i(TAG, "run=$run t=$now source=${source.name} phase=${phase.name} display=$display wid=$window holder=$holder thread=$thread" +
                " elapsed=${elapsedMs.coerceIn(-1L, 120_000L)} queue=${queuedMs.coerceIn(-1L, 120_000L)} result=${result.name} omitted=$omitted")
        }
    }

    fun transition(source: Source, phase: Phase, display: Int) {
        event(source, phase, display)
        probeMainAfterTransition()
    }

    fun viewDisplay(view: View?): Int = runCatching { view?.display?.displayId ?: -1 }.getOrDefault(-1)
    fun presentationDisplay(presentation: Presentation): Int =
        runCatching { presentation.display.displayId }.getOrDefault(-1)

    /** At most one posted callback around a real transition. No polling, dumpsys, or blocking wait. */
    fun probeMainAfterTransition() {
        runCatching {
            if (Looper.myLooper() != Looper.getMainLooper() || mainProbePending) return@runCatching
            val start = SystemClock.uptimeMillis()
            mainProbePending = true
            val posted = runCatching {
                mainHandler.postDelayed({
                    mainProbePending = false
                    runCatching {
                        val elapsed = SystemClock.uptimeMillis() - start
                        if (elapsed >= MAIN_LATE_MS) event(Source.MAIN_QUEUE, Phase.MAIN_DISPATCH_DELAY,
                            elapsedMs = elapsed - MAIN_PROBE_DELAY_MS)
                    }
                }, MAIN_PROBE_DELAY_MS)
            }.getOrDefault(false)
            if (!posted) mainProbePending = false
        }
    }

    fun install(application: Application) {
        runCatching { application.registerActivityLifecycleCallbacks(HostTransitions()) }
    }

    private class HostTransitions : Application.ActivityLifecycleCallbacks {
        private data class FocusHook(val view: View, val observer: ViewTreeObserver,
                                     val listener: ViewTreeObserver.OnWindowFocusChangeListener)
        private val focusHooks = mutableMapOf<Activity, FocusHook>() // Lifecycle callbacks run on main.

        private fun source(activity: Activity): Source? = when (activity) {
            is MainActivity -> Source.CONSOLE
            is DesktopActivity -> Source.LOCAL_DESKTOP
            is ExternalDesktopActivity -> Source.EXTERNAL_DESKTOP
            else -> null
        }
        private fun trace(activity: Activity, phase: Phase) {
            val role = source(activity) ?: return
            runCatching { transition(role, phase, activity.window.peekDecorView()?.display?.displayId ?: -1) }
        }
        private fun detachFocus(hook: FocusHook) {
            // A pending decor observer can merge into an attached observer; remove both if alive.
            runCatching {
                if (hook.observer.isAlive) hook.observer.removeOnWindowFocusChangeListener(hook.listener)
            }
            runCatching {
                val current = hook.view.viewTreeObserver
                if (current !== hook.observer && current.isAlive) current.removeOnWindowFocusChangeListener(hook.listener)
            }
        }

        private fun observeFocus(activity: Activity) {
            runCatching {
                val role = source(activity) ?: return@runCatching
                val view = activity.window.peekDecorView()
                val observer = view?.viewTreeObserver
                val old = focusHooks[activity]
                if (old != null && old.view === view && old.observer === observer && observer?.isAlive == true) return@runCatching
                focusHooks.remove(activity)?.let(::detachFocus)
                if (view == null || observer == null || !observer.isAlive) return@runCatching
                val listener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
                    runCatching {
                        transition(role, if (focused) Phase.FOCUS_GAIN else Phase.FOCUS_LOSS, viewDisplay(view))
                    }
                }
                observer.addOnWindowFocusChangeListener(listener)
                focusHooks[activity] = FocusHook(view, observer, listener)
            }
        }

        override fun onActivityPreCreated(activity: Activity, state: Bundle?) = trace(activity, Phase.BEFORE_CREATE)
        override fun onActivityPreResumed(activity: Activity) = trace(activity, Phase.BEFORE_RESUME)
        override fun onActivityPrePaused(activity: Activity) = trace(activity, Phase.BEFORE_PAUSE)
        override fun onActivityPreDestroyed(activity: Activity) = trace(activity, Phase.BEFORE_DESTROY)
        override fun onActivityCreated(activity: Activity, state: Bundle?) {
            trace(activity, Phase.CREATED)
            observeFocus(activity)
        }
        override fun onActivityStarted(activity: Activity) {
            trace(activity, Phase.STARTED)
            observeFocus(activity)
        }
        override fun onActivityResumed(activity: Activity) {
            trace(activity, Phase.RESUMED)
            observeFocus(activity)
        }
        override fun onActivityPaused(activity: Activity) = trace(activity, Phase.PAUSED)
        override fun onActivityStopped(activity: Activity) = trace(activity, Phase.STOPPED)
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) {
            trace(activity, Phase.DESTROYED)
            focusHooks.remove(activity)?.let(::detachFocus)
        }
    }
}
