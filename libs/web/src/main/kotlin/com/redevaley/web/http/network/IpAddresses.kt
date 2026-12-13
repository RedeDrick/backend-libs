package com.redevaley.web.http.network

import java.net.InetAddress

/** Strict IP literal parsing: never performs a DNS lookup and rejects legacy IPv4 forms. */
object IpAddresses {
    private val ipv4 = Regex("""^(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}$""")
    private val ipv6Chars = Regex("^[0-9A-Fa-f:.]+$")

    /** Parses an IP literal, or a forwarded hop such as `1.2.3.4:5678` or `[::1]:80`. Returns null otherwise. */
    fun parse(value: String): InetAddress? {
        val text = value.trim().let(::stripPort).substringBefore('%')
        if (text.isEmpty() || text.length > MAX_LITERAL_LENGTH) return null
        return when {
            ipv4.matches(text) -> runCatching { InetAddress.ofLiteral(text) }.getOrNull()
            ':' in text && ipv6Chars.matches(text) -> runCatching { InetAddress.ofLiteral(text) }.getOrNull()
            else -> null
        }
    }

    /** Textual form used as rate-limit key and forwarded upstream. IPv4-mapped IPv6 becomes IPv4. */
    fun canonical(address: InetAddress): String = address.hostAddress.substringBefore('%')

    private fun stripPort(value: String): String = when {
        value.startsWith('[') -> value.substringAfter('[').substringBefore(']')
        value.count { it == ':' } == 1 -> value.substringBefore(':')
        else -> value
    }

    private const val MAX_LITERAL_LENGTH = 64
}

/** An address block such as `10.0.0.0/8` or `2400:cb00::/32`; a plain address is a /32 or /128. */
class IpNetwork private constructor(private val network: ByteArray, private val prefixLength: Int) {

    fun contains(address: InetAddress): Boolean {
        val candidate = address.address
        if (candidate.size != network.size) return false
        return (0 until prefixLength).all { bit -> candidate.bit(bit) == network.bit(bit) }
    }

    private fun ByteArray.bit(index: Int): Int =
        (this[index / BITS_PER_BYTE].toInt() shr (BITS_PER_BYTE - 1 - index % BITS_PER_BYTE)) and 1

    override fun toString(): String = "${InetAddress.getByAddress(network).hostAddress}/$prefixLength"

    companion object {
        /** Parses `address` or `address/prefix`. Returns null when the text is not an IP literal or CIDR. */
        fun parseOrNull(value: String): IpNetwork? {
            val address = IpAddresses.parse(value.substringBefore('/')) ?: return null
            val maxPrefix = address.address.size * BITS_PER_BYTE
            val prefix = if ('/' in value) {
                value.substringAfter('/').toIntOrNull()?.takeIf { it in 0..maxPrefix }
                    ?: throw IllegalArgumentException("Invalid CIDR prefix in '$value'")
            } else {
                maxPrefix
            }
            return IpNetwork(address.address, prefix)
        }

        fun of(address: InetAddress): IpNetwork = IpNetwork(address.address, address.address.size * BITS_PER_BYTE)

        private const val BITS_PER_BYTE = 8
    }
}
