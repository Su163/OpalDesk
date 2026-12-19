package io.github.lengsukq.opaldesk.extensions.airplay

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPlayPinFlowTest {
    @Test
    fun earlyUiSubmissionSurvivesMissingAcknowledgementBeforeVerifiedFreshSession() {
        val actions = mutableListOf<String>()
        val submitted = CompletableFuture<CharArray>()
        val pin = CharArray(4) { '2' }
        val result = AirPlayPinFlow.run(
            showPinInput = { actions += "show"; submitted.complete(pin) },
            startDisplay = { actions += "start"; pinStartTimeout() },
            awaitPin = { actions += "await"; submitted.getNow(null) },
            reopen = { actions += "reopen" },
            verifyPairing = {
                actions += "verify"
                assertTrue(it().contentEquals(CharArray(4) { '2' }))
                "verified"
            },
        )
        assertEquals("verified", result)
        assertEquals(listOf("show", "start", "await", "reopen", "verify"), actions)
        assertTrue(pin.all { it == '\u0000' })
    }

    @Test
    fun missingUserInputDoesNotReopenOrInvokeVerification() {
        assertThrows(TimeoutException::class.java) {
            AirPlayPinFlow.run(
                showPinInput = {},
                startDisplay = { pinStartTimeout() },
                awaitPin = { throw TimeoutException() },
                reopen = { error("must not reopen") },
                verifyPairing = { error("must not verify") },
            )
        }
    }

    @Test
    fun explicitRejectionNeverConsumesBufferedPin() {
        assertThrows(IOException::class.java) {
            AirPlayPinFlow.run(
                showPinInput = {},
                startDisplay = { throw IOException("pair-pin-start HTTP 403") },
                awaitPin = { error("must not consume") },
                reopen = { error("must not retry") },
                verifyPairing = { error("must not verify") },
            )
        }
    }

    private fun pinStartTimeout(): Nothing =
        throw AirPlayAuthFailure(AirPlayAuthRequest.PIN_START.timeoutCode, SocketTimeoutException())
}
