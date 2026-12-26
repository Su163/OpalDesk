package io.github.lengsukq.opaldesk.extensions.carplay

import com.mcarplay.app.transport.DuplexStream
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class RfcommStreamEvidenceTest {
    private class Stream : DuplexStream {
        var count = 1
        var readError: IOException? = null
        var writeError: IOException? = null
        var written: ByteArray? = null
        var closed = false
        override fun read(buffer: ByteArray): Int {
            readError?.let { throw it }
            if (count > 0) buffer[0] = 42
            return count
        }
        override fun write(bytes: ByteArray) {
            writeError?.let { throw it }
            written = bytes
        }
        override fun close() { closed = true }
    }

    @Test fun successIsTransparentAndTeardownDoesNotImplyPeerFailure() {
        val source = Stream()
        val evidence = RfcommStreamEvidence()
        val observed = evidence.observe(source)
        val buffer = ByteArray(2)
        assertEquals(1, observed.read(buffer))
        assertEquals(42, buffer[0].toInt())
        observed.write(buffer)
        assertSame(buffer, source.written)
        observed.close()
        assertTrue(source.closed)
        source.count = -1
        assertEquals(-1, observed.read(buffer))
        assertEquals("iap2_verify_io_tnone", evidence.describe("iap2_verify_io"))
        assertEquals("certificate_changed", evidence.describe("certificate_changed"))
    }

    @Test fun firstObservedReadFailureIsRetainedWithoutMessagesOrPayload() {
        val source = Stream()
        val evidence = RfcommStreamEvidence()
        val observed = evidence.observe(source)
        val error = IOException("private receiver name")
        source.readError = error
        assertSame(error, assertThrows(IOException::class.java) { observed.read(ByteArray(1)) })
        source.writeError = error
        assertSame(error, assertThrows(IOException::class.java) { observed.write(ByteArray(1)) })
        assertEquals("iap2_verify_io_tread", evidence.describe("iap2_verify_io"))
        assertEquals("iap2_verify_timeout", evidence.describe("iap2_verify_timeout"))
    }

    @Test fun distinguishesAnEofFromWriteFailureAndAnUnobservedSocketFailure() {
        val source = Stream()
        val eof = RfcommStreamEvidence()
        source.count = -1
        assertEquals(-1, eof.observe(source).read(ByteArray(1)))
        assertEquals("iap2_verify_closed_teof", eof.describe("iap2_verify_closed"))
        val write = RfcommStreamEvidence()
        source.writeError = IOException("private")
        assertThrows(IOException::class.java) { write.observe(source).write(ByteArray(1)) }
        assertEquals("iap2_verify_io_twrite", write.describe("iap2_verify_io"))
    }
}
