package io.github.lengsukq.opaldesk.extensions.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class AirPlayHandshakeTest {
    @Test
    fun explicitReceiverPinFlagSkipsTransientOnlyInAutoMode() {
        for (mode in listOf("auto", "pin", "transient")) {
            val calls = mutableListOf<String>()
            fun keys() = AirPlayPairVerify.SessionKeys.fromSharedSecret(ByteArray(32) { 1 })
            AirPlayHandshake.authenticate(
                remembered = false, mode = mode, transientAdvertised = true,
                receiverRequestsPin = AirPlayHandshake.receiverRequestsOnScreenPin(1L shl 9),
                verifyRemembered = { error("unexpected") },
                transient = { calls.add("transient"); keys() },
                pairPin = { calls.add("pin"); keys() },
            ).close()
            assertEquals(listOf(if (mode == "transient") "transient" else "pin"), calls)
        }
    }

    @Test
    fun playbackPasswordFlagIsNotAnOnScreenPinHint() {
        assertEquals(false, AirPlayHandshake.receiverRequestsOnScreenPin(0))
        assertEquals(false, AirPlayHandshake.receiverRequestsOnScreenPin(1L shl 7))
        assertEquals(false, AirPlayHandshake.receiverRequestsOnScreenPin((1L shl 7) or (1L shl 9)))
    }

    @Test
    fun timeoutReportingUsesOnlyTheFixedRequestStage() {
        assertEquals(
            listOf("airplay_pin_start_timeout", "airplay_pair_setup_timeout", "airplay_pair_verify_timeout"),
            AirPlayAuthRequest.entries.map { stage ->
                assertThrows(AirPlayAuthFailure::class.java) {
                    stage.run { throw SocketTimeoutException("must not enter the returned code") }
                }.reason
            },
        )
    }

    @Test
    fun knownPeerCannotDowngradeAfterTransportOrIdentityFailure() {
        for (mode in listOf("auto", "pin", "transient")) {
            for (failure in listOf(IOException(), AirPlayAuthFailure("airplay_identity_changed"))) {
                val calls = mutableListOf<String>()
                val error = assertThrows(AirPlayAuthFailure::class.java) {
                    AirPlayHandshake.authenticate(
                        remembered = true, mode = mode, transientAdvertised = true, receiverRequestsPin = true,
                        verifyRemembered = { calls.add("verify"); throw failure },
                        transient = { calls.add("transient"); error("unexpected") },
                        pairPin = { calls.add("pin"); error("unexpected") },
                    )
                }
                assertEquals(listOf("verify"), calls)
                assertEquals((failure as? AirPlayAuthFailure)?.reason ?: "airplay_verify", error.reason)
            }
        }
    }

    @Test
    fun autoModeRetriesPinOnceAfterTransientFailure() {
        val calls = mutableListOf<String>()
        AirPlayHandshake.authenticate(
            remembered = false, mode = "auto", transientAdvertised = true,
            verifyRemembered = { error("should not verify") },
            transient = { calls.add("transient"); throw IOException("pair-setup HTTP 403") },
            pairPin = {
                calls.add("pin")
                AirPlayPairVerify.SessionKeys.fromSharedSecret(ByteArray(32) { 7 })
            },
            onTransientFallback = { calls.add("reopen") },
        ).use { assertEquals(32, it.controlWriteKey().size) }
        assertEquals(listOf("transient", "reopen", "pin"), calls)
    }

    @Test
    fun transientOnlyDoesNotRetryPinOrReopen() {
        val calls = mutableListOf<String>()
        val failure = assertThrows(AirPlayAuthFailure::class.java) {
            AirPlayHandshake.authenticate(
                remembered = false, mode = "transient", transientAdvertised = true,
                verifyRemembered = { error("should not verify") },
                transient = { calls.add("transient"); throw IOException("pair-setup error 2") },
                pairPin = { calls.add("pin"); error("should not pair") },
                onTransientFallback = { calls.add("reopen") },
            )
        }
        assertEquals("airplay_pair_rejected", failure.reason)
        assertEquals(listOf("transient"), calls)
    }

    @Test
    fun transientRejectionOrMissingCapabilityNeverReachesStreaming() {
        for (advertised in listOf(true, false)) {
            var attempted = false
            val error = assertThrows(AirPlayAuthFailure::class.java) {
                AirPlayHandshake.authenticate(
                    remembered = false, mode = "transient", transientAdvertised = advertised,
                    verifyRemembered = { error("unexpected") },
                    transient = { attempted = true; throw IOException("rejected") },
                    pairPin = { error("unexpected") },
                )
            }
            assertEquals(advertised, attempted)
            assertEquals("airplay_pair_rejected", error.reason)
        }
    }

    @Test
    fun firstConnectionRequiresPinUnlessEncryptedTransientIsAdvertisedAndAllowed() {
        for (mode in listOf("auto", "pin")) {
            for (advertised in listOf(true, false)) {
                var pairedByPin = false
                AirPlayHandshake.authenticate(
                    remembered = false, mode = mode, transientAdvertised = advertised,
                    verifyRemembered = { error("unexpected") },
                    transient = { AirPlayPairVerify.SessionKeys.fromSharedSecret(ByteArray(32) { 1 }) },
                    pairPin = {
                        pairedByPin = true
                        AirPlayPairVerify.SessionKeys.fromSharedSecret(ByteArray(32) { 2 })
                    },
                ).use { assertTrue(it.controlWriteKey().size == 32) }
                assertEquals(mode == "pin" || !advertised, pairedByPin)
            }
        }
    }
}
