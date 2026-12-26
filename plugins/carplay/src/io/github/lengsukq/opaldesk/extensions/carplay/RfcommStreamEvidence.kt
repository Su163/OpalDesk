package io.github.lengsukq.opaldesk.extensions.carplay

import com.mcarplay.app.transport.DuplexStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Observe only the first socket failure before local close. No payload, byte counts or error messages. */
internal class RfcommStreamEvidence {
    private enum class Observation(val token: String) { NONE("none"), EOF("eof"), READ("read"), WRITE("write") }

    private val first = AtomicReference(Observation.NONE)
    private val closing = AtomicBoolean()

    private fun saw(value: Observation) {
        if (!closing.get()) first.compareAndSet(Observation.NONE, value)
    }

    fun observe(stream: DuplexStream): DuplexStream = object : DuplexStream {
        override fun read(buffer: ByteArray): Int {
            try {
                return stream.read(buffer).also { if (it < 0) saw(Observation.EOF) }
            } catch (error: IOException) {
                saw(Observation.READ)
                throw error
            }
        }

        override fun write(bytes: ByteArray) {
            try {
                stream.write(bytes)
            } catch (error: IOException) {
                saw(Observation.WRITE)
                throw error
            }
        }

        override fun close() {
            closing.set(true)
            stream.close()
        }
    }

    fun describe(code: String): String =
        if (code.startsWith("iap2_") && (code.endsWith("_io") || code.endsWith("_closed"))) {
            "${code}_t${first.get().token}"
        } else code
}
