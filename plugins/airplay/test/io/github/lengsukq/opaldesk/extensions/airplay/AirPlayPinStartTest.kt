package io.github.lengsukq.opaldesk.extensions.airplay

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPlayPinStartTest {
    @Test
    fun pairsUsingDistinctEncryptedModeSelectorsAndSameClientIdentity() {
        val socket = StubSocket(200)
        val mode = AirPlayHapMode.SCREEN_CAPTURE
        AirPlayRtspClient(socket, "session", "client").use {
            it.startPinPairing(mode.pinDisplayHeaders("identity"))
        }
        val request = socket.sent.toString("US-ASCII")
        assertTrue(request.contains("X-Apple-HKP: 5"))
        assertTrue(request.contains("X-Apple-Client-ID: identity"))
        assertTrue(request.contains("X-Apple-SupportedPINLengths: 4"))
        assertEquals("4", AirPlayHapMode.TRANSIENT.headers("identity")["X-Apple-HKP"])
        assertEquals("5", mode.headers("identity")["X-Apple-HKP"])
    }

    @Test
    fun sendsExplicitEmptyBodyAndAllowsAsynchronousPinDisplay() {
        for (status in listOf(200, 453)) {
            val socket = StubSocket(status)
            AirPlayRtspClient(socket, "session", "client").use { it.startPinPairing() }
            val request = socket.sent.toString("US-ASCII")
            assertTrue(request.startsWith("POST /pair-pin-start RTSP/1.0\r\n"))
            assertTrue(request.endsWith("Content-Length: 0\r\n\r\n"))
        }
    }

    @Test
    fun pinStartRejectsAuthenticationAndOtherProtocolErrors() {
        for (status in listOf(401, 403, 500)) {
            AirPlayRtspClient(StubSocket(status), "session", "client").use { rtsp ->
                val rejected = assertThrows(IOException::class.java) { rtsp.startPinPairing() }
                assertEquals("pair-pin-start HTTP $status", rejected.message)
            }
        }
    }

    @Test
    fun transientTimeoutIsNotReportedAsReceiverRejection() {
        val failure = assertThrows(AirPlayAuthFailure::class.java) {
            AirPlayHandshake.authenticate(
                remembered = false, mode = "transient", transientAdvertised = true,
                verifyRemembered = { error("unexpected") },
                transient = { throw SocketTimeoutException() },
                pairPin = { error("unexpected") },
            )
        }
        assertEquals("airplay_timeout", failure.reason)
    }

    private class StubSocket(status: Int) : Socket() {
        val sent = ByteArrayOutputStream()
        private val response = ByteArrayInputStream(
            "RTSP/1.0 $status Response\r\nContent-Length: 0\r\n\r\n".toByteArray(Charsets.US_ASCII),
        )
        override fun getInputStream(): InputStream = response
        override fun getOutputStream(): OutputStream = sent
        override fun setSoTimeout(timeout: Int) = Unit
    }
}
