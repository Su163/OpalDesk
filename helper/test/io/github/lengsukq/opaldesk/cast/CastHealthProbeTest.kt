package io.github.lengsukq.opaldesk.cast

import org.junit.Assert.*
import org.junit.Test
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class CastHealthProbeTest {
    @Test fun exactFullLeafPinOnlyAndRevocationReadAtHandshake() {
        // A currently valid public certificate already bundled with the JVM: no test private key
        // or real OpalDesk pairing is required, and no network is contacted.
        val cert = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(null as KeyStore?)
        }.trustManagers.filterIsInstance<X509TrustManager>().flatMap { it.acceptedIssuers.toList() }
            .first { runCatching { it.checkValidity() }.isSuccess }
        var saved = MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }
        val verifier = CastHealthProbe.PinnedPeer { saved }
        verifier.checkServerTrusted(arrayOf(cert), "RSA")
        saved = "00".repeat(32)
        assertThrows(CertificateException::class.java) { verifier.checkServerTrusted(arrayOf(cert), "RSA") }
        saved = ""
        assertThrows(CertificateException::class.java) { verifier.checkServerTrusted(arrayOf(cert), "RSA") }
        assertThrows(CertificateException::class.java) { verifier.checkServerTrusted(emptyArray<X509Certificate>(), "RSA") }
    }

    @Test fun acceptsOnlySuccessfulBoundedOpalCastHealthRatherThanAnOpenPortOrRedirect() {
        val health = """{"ok":true,"role":"cast","deviceName":"Tablet","protocolVersion":2}"""
        fun response(status: String, body: String) = "HTTP/1.1 $status\r\nConnection: close\r\n\r\n$body"
        assertEquals("Tablet", CastHealthProbe.parseResponse(response("200 OK", health))?.deviceName)
        assertNull(CastHealthProbe.parseResponse(response("302 Found", health)))
        assertNull(CastHealthProbe.parseResponse(response("200 OK", """{"ok":true,"role":"other"}""")))
        assertNull(CastHealthProbe.parseResponse(response("200 OK", "x".repeat(9000))))
    }

    @Test fun closingScopeTerminatesInflightSocketsAndDeclinesLateWork() {
        val sockets = CastProbeSockets()
        Socket().use { first ->
            Socket().use { second ->
                assertTrue(sockets.register(first))
                sockets.close()
                assertTrue(first.isClosed)
                assertFalse(sockets.register(second))
                sockets.close()
            }
        }
    }
}
