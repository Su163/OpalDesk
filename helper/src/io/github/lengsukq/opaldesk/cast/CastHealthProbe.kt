package io.github.lengsukq.opaldesk.cast

import android.net.Network
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/** Anonymous service identification only. This never opens a session, enrolls a peer, sends a token,
 * or marks a certificate trusted. Connecting still uses the usual pairing and pin checks. */
internal object CastHealthProbe {
    private const val PORT = UsbTetherGatewayPolicy.DEFAULT_CAST_PORT
    private const val RESPONSE_LIMIT = 8192

    /** No first-use trust here. The leaf must be the exact certificate previously approved for
     * this private address; changing the cert requires normal user pairing, not a scan. */
    internal class PinnedPeer(private val approvedPin: () -> String) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
            throw CertificateException("Client certificates not supported")
        }
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val leaf = chain.firstOrNull() ?: throw CertificateException("Missing peer certificate")
            leaf.checkValidity()
            val pin = approvedPin()
            if (!matches(pin, leaf.encoded)) throw CertificateException("Previously approved certificate required")
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    internal fun matches(pin: String, encoded: ByteArray): Boolean {
        if (!pin.matches(Regex("[0-9a-f]{64}")) || encoded.isEmpty()) return false
        val actual = MessageDigest.getInstance("SHA-256").digest(encoded)
        val expected = ByteArray(32) { pin.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        return MessageDigest.isEqual(expected, actual)
    }

    fun read(network: Network, host: String, timeout: Int, scope: CastProbeSockets,
        approvedPin: () -> String): UsbTetherGatewayPolicy.CastHealthInfo? {
        if (timeout !in 100..2000 || PrivateCastRange.parse(host)?.hosts() != listOf(host)) return null
        if (!CastRangePeerSelection.validPin(approvedPin())) return null // no socket to unpaired addresses
        val deadline = SystemClock.elapsedRealtime() + 3L * timeout
        return try {
            network.socketFactory.createSocket().use { raw ->
                if (!scope.register(raw)) return null
                try {
                    raw.connect(InetSocketAddress(host, PORT), timeout)
                    raw.soTimeout = timeout
                    val pinned = SSLContext.getInstance("TLS").apply {
                        init(null, arrayOf<TrustManager>(PinnedPeer(approvedPin)), null)
                    }.socketFactory
                    (pinned.createSocket(raw, host, PORT, true) as SSLSocket).use { tls ->
                        tls.soTimeout = timeout
                        tls.startHandshake()
                        val leaf = tls.session.peerCertificates.firstOrNull() as? X509Certificate ?: return null
                        if (!matches(approvedPin(), leaf.encoded)) return null // pairing revoked during handshake
                        val request = "GET /health HTTP/1.1\r\nHost: $host:$PORT\r\nConnection: close\r\n\r\n"
                        tls.outputStream.write(request.toByteArray(Charsets.US_ASCII))
                        tls.outputStream.flush()
                        val bytes = ByteArrayOutputStream()
                        val chunk = ByteArray(1024)
                        val input = tls.inputStream
                        while (SystemClock.elapsedRealtime() < deadline && bytes.size() <= RESPONSE_LIMIT) {
                            val count = input.read(chunk)
                            if (count < 0) {
                                return parseResponse(bytes.toString("UTF-8")).takeIf { matches(approvedPin(), leaf.encoded) }
                            }
                            bytes.write(chunk, 0, count)
                        }
                        null
                    }
                } finally {
                    scope.release(raw)
                }
            }
        } catch (_: Exception) { null }
    }

    internal fun parseResponse(payload: String): UsbTetherGatewayPolicy.CastHealthInfo? {
        if (payload.length > RESPONSE_LIMIT) return null
        val split = payload.indexOf("\r\n\r\n")
        if (split < 0) return null
        val status = payload.substringBefore("\r\n").split(' ')
        if (status.size < 2 || status[0] !in setOf("HTTP/1.0", "HTTP/1.1") || status[1] != "200") return null
        return UsbTetherGatewayPolicy.parseCastHealthJson(payload.substring(split + 4))
    }
}

/** Cancel closes even a TLS handshake immediately; stop-before-register is also safe. */
internal class CastProbeSockets : AutoCloseable {
    private val active = mutableSetOf<Socket>()
    private var closed = false
    @Synchronized fun register(socket: Socket): Boolean = !closed && active.add(socket)
    @Synchronized fun release(socket: Socket) { active.remove(socket) }
    override fun close() {
        val sockets = synchronized(this) {
            closed = true
            active.toList().also { active.clear() }
        }
        sockets.forEach { runCatching { it.close() } }
    }
}
