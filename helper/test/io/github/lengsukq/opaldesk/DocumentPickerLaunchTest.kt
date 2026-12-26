package io.github.lengsukq.opaldesk

import android.content.ActivityNotFoundException
import io.github.lengsukq.opaldesk.ui.DocumentPickerFailure
import io.github.lengsukq.opaldesk.ui.launchDocumentPicker
import org.junit.Assert.*
import org.junit.Test

class DocumentPickerLaunchTest {
    @Test fun supportedDeviceStartsPickerExactlyOnce() {
        var starts = 0
        launchDocumentPicker(onFailure = { fail("The system accepted this launch") }) { starts++ }
        assertEquals(1, starts)
    }

    @Test fun missingDocumentActivityReportsAbsenceWithoutRetrying() {
        assertRefusal(ActivityNotFoundException(), DocumentPickerFailure.NO_HANDLER)
    }

    @Test fun runtimeSecurityRestrictionIsNotTreatedAsMissingFiles() {
        assertRefusal(SecurityException("blocked by system"), DocumentPickerFailure.SYSTEM_RESTRICTED)
    }

    @Test fun rejectedFrameworkLaunchIsNotMisreportedAsMissingPicker() {
        assertRefusal(IllegalStateException("launcher lifecycle"), DocumentPickerFailure.LAUNCH_FAILED)
    }

    @Test fun feedbackFailurePropagatesOutsideTheLaunchBoundary() {
        val cause = IllegalStateException("UI failure")
        val thrown = assertThrows(IllegalStateException::class.java) {
            launchDocumentPicker(onFailure = { throw cause }) { throw ActivityNotFoundException() }
        }
        assertSame(cause, thrown)
    }

    @Test fun fatalErrorsAreNotConvertedToLaunchFailures() {
        val cause = AssertionError("invariant")
        val thrown = assertThrows(AssertionError::class.java) {
            launchDocumentPicker(onFailure = { fail("This was not a recoverable framework failure") }) { throw cause }
        }
        assertSame(cause, thrown)
    }

    private fun assertRefusal(cause: RuntimeException, expected: DocumentPickerFailure) {
        val reported = mutableListOf<DocumentPickerFailure>()
        var starts = 0
        launchDocumentPicker(onFailure = { reported.add(it) }) {
            starts++
            throw cause
        }
        assertEquals(1, starts)
        assertEquals(listOf(expected), reported)
    }
}
