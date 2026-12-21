package io.github.lengsukq.opaldesk

import org.junit.Assert.*
import org.junit.Test

class RemovedDisplayTaskFinishTest {
    @Test fun normalRemovalNeedsOnlyOneTaskCall() {
        val attempts = mutableListOf<String>()
        val closed = finishRemovedDisplayTask(
            removeTask = { attempts += "remove" },
            finishActivity = { fail("Normal removal needs no fallback") },
            frameworkRejected = { fail("Normal removal did not fail") },
        )
        assertTrue(closed)
        assertEquals(listOf("remove"), attempts)
    }

    @Test fun remoteNullOnTaskRemovalFallsBackToFinishingTheActivity() {
        val attempts = mutableListOf<String>()
        val closed = finishRemovedDisplayTask(
            removeTask = {
                attempts += "remove"
                throw binderNull()
            },
            finishActivity = { attempts += "finish" },
            frameworkRejected = { attempts += it.name },
        )
        assertTrue(closed)
        assertEquals(listOf("remove", "REMOVE_TASK", "finish"), attempts)
    }

    @Test fun refusalOnBothCallsStopsAndLetsTheCallerDisposeTheRenderer() {
        val rejections = mutableListOf<RemovedDisplayFinishStep>()
        val closed = finishRemovedDisplayTask(
            removeTask = { throw binderNull() },
            finishActivity = { throw binderNull() },
            frameworkRejected = { rejections += it },
        )
        assertFalse(closed)
        assertEquals(listOf(RemovedDisplayFinishStep.REMOVE_TASK, RemovedDisplayFinishStep.FINISH_ACTIVITY), rejections)
    }

    @Test fun unrelatedExceptionsStillPropagate() {
        val failures = listOf(
            NullPointerException("local failure"),
            IllegalStateException("different framework failure"),
            binderNull().apply {
                stackTrace = stackTrace.map { frame ->
                    if (frame.methodName == "finishActivity") frame.copyWithMethod("startActivity") else frame
                }.toTypedArray()
            },
        )
        for (failure in failures) {
            val thrown = assertThrows(RuntimeException::class.java) {
                finishRemovedDisplayTask(
                    removeTask = { throw failure },
                    finishActivity = { fail("Unrelated failure must not silently fall back") },
                    frameworkRejected = { fail("Unrelated failure is not an expected Binder reply") },
                )
            }
            assertSame(failure, thrown)
        }
    }

    @Test fun unrelatedFailureInTheFallbackStillPropagates() {
        val failure = NullPointerException("local fallback failure")
        val rejections = mutableListOf<RemovedDisplayFinishStep>()
        val thrown = assertThrows(NullPointerException::class.java) {
            finishRemovedDisplayTask(
                removeTask = { throw binderNull() },
                finishActivity = { throw failure },
                frameworkRejected = { rejections += it },
            )
        }
        assertSame(failure, thrown)
        assertEquals(listOf(RemovedDisplayFinishStep.REMOVE_TASK), rejections)
    }

    private fun binderNull() = NullPointerException("remote finishActivity failed").apply {
        stackTrace = arrayOf(
            StackTraceElement("android.os.Parcel", "readException", "Parcel.java", 2282),
            StackTraceElement("android.app.IActivityTaskManager\$Stub\$Proxy", "finishActivity", "IActivityTaskManager.java", 4270),
            StackTraceElement("android.app.Activity", "finish", "Activity.java", 6382),
        )
    }

    private fun StackTraceElement.copyWithMethod(method: String) =
        StackTraceElement(className, method, fileName, lineNumber)
}
