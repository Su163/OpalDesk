package io.github.lengsukq.opaldesk.cast

/** Private IPv4 only. Numeric parsing cannot initiate DNS; no arbitrary ports or routing overrides. */
internal class PrivateCastRange private constructor(private val first: Long, private val last: Long) {
    fun hosts(): List<String> = (first..last).map(::address)

    companion object {
        const val MAX_ADDRESSES = 32

        fun parse(input: String): PrivateCastRange? {
            val raw = input.trim()
            if (raw.isEmpty() || raw.length > 48) return null
            val (first, last) = when {
                '/' in raw -> {
                    val value = parseIpv4(raw.substringBefore('/')) ?: return null
                    val bits = raw.substringAfter('/').takeIf { it.matches(Regex("[0-9]{2}")) }?.toIntOrNull() ?: return null
                    if (bits !in 27..32) return null
                    val size = 1L shl (32 - bits)
                    val base = value and (size - 1).inv()
                    if (size > 2) base + 1 to base + size - 2 else base to base + size - 1
                }
                '-' in raw -> {
                    val a = parseIpv4(raw.substringBefore('-').trim()) ?: return null
                    val b = parseIpv4(raw.substringAfter('-').trim()) ?: return null
                    a to b
                }
                else -> {
                    val address = parseIpv4(raw) ?: return null
                    address to address
                }
            }
            if (last < first || last - first >= MAX_ADDRESSES || !isPrivate(first) || !isPrivate(last)) return null
            return PrivateCastRange(first, last)
        }

        fun parseIpv4(input: String): Long? {
            val parts = input.split('.')
            if (parts.size != 4) return null
            var result = 0L
            for (part in parts) {
                if (part.isEmpty() || part.length > 3 || (part.length > 1 && part.first() == '0') ||
                    part.any { it !in '0'..'9' }) return null
                val octet = part.toInt()
                if (octet > 255) return null
                result = (result shl 8) or octet.toLong()
            }
            return result
        }

        fun address(value: Long): String = (3 downTo 0).joinToString(".") { ((value ushr (8 * it)) and 255).toString() }

        private fun isPrivate(value: Long): Boolean = value ushr 24 == 10L ||
            value ushr 20 == 0xAC1L || value ushr 16 == 0xC0A8L
    }
}
