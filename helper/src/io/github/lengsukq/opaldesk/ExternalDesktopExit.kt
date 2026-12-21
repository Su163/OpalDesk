package io.github.lengsukq.opaldesk

/** Display removal, trackpad exit and Activity destruction all run on the UI thread. */
internal class ExternalDesktopExit {
    var closed = false
        private set

    fun canRoute(finishing: Boolean, ownsDaemon: Boolean) = !closed && !finishing && ownsDaemon

    fun releaseOnce(ownsDaemon: Boolean, release: () -> Unit) {
        if (closed) return
        closed = true
        if (ownsDaemon) release()
    }
}

internal enum class RemovedDisplayFinishStep { REMOVE_TASK, FINISH_ACTIVITY }

internal fun finishRemovedDisplayTask(
    removeTask: () -> Unit,
    finishActivity: () -> Unit,
    frameworkRejected: (RemovedDisplayFinishStep) -> Unit,
): Boolean {
    if (tryFinishRemovedDisplay(RemovedDisplayFinishStep.REMOVE_TASK, removeTask, frameworkRejected)) return true
    return tryFinishRemovedDisplay(RemovedDisplayFinishStep.FINISH_ACTIVITY, finishActivity, frameworkRejected)
}

private fun tryFinishRemovedDisplay(
    step: RemovedDisplayFinishStep,
    finish: () -> Unit,
    frameworkRejected: (RemovedDisplayFinishStep) -> Unit,
): Boolean = try {
    finish()
    true
} catch (failure: NullPointerException) {
    // Only a finishActivity reply delivered through Android's Binder can trigger this fallback.
    // A local null dereference or a different framework failure is not an unplug recovery.
    val fromParcel = failure.stackTrace.any { it.className == "android.os.Parcel" && it.methodName == "readException" }
    val fromFinish = failure.stackTrace.any {
        it.className == "android.app.IActivityTaskManager\$Stub\$Proxy" && it.methodName == "finishActivity"
    }
    if (!fromParcel || !fromFinish) throw failure
    frameworkRejected(step)
    false
}
