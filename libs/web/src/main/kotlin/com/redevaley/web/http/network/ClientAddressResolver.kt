package com.redevaley.web.http.network

import java.net.InetAddress

/**
 * Decides which address is the client.
 *
 * The TCP peer is the only fact. Only when the peer is a trusted proxy is X-Forwarded-For read,
 * and then from the RIGHT: every proxy appends the address it saw, so the right-most hop that is
 * not a trusted proxy is the client. Hops to its left were written by the client and are ignored.
 * A malformed hop stops the walk and the last proven address is used.
 */
class ClientAddressResolver(private val trustedProxies: TrustedProxies) {

    data class Resolution(
        val clientIp: String,
        /** True when the TCP peer is a trusted proxy, so its X-Forwarded-Host/Proto may be honored. */
        val peerIsTrustedProxy: Boolean,
    )

    fun resolve(peer: String, forwardedFor: List<String>): Resolution {
        val peerAddress = IpAddresses.parse(peer)
        return when {
            peerAddress == null -> Resolution(peer, peerIsTrustedProxy = false)
            !trustedProxies.isTrusted(peerAddress) -> Resolution(IpAddresses.canonical(peerAddress), peerIsTrustedProxy = false)
            else -> Resolution(IpAddresses.canonical(walk(peerAddress, forwardedFor)), peerIsTrustedProxy = true)
        }
    }

    private fun walk(peer: InetAddress, forwardedFor: List<String>): InetAddress {
        val hops = forwardedFor.asSequence()
            .flatMap { it.split(',') }
            .map(String::trim)
            .filter(String::isNotEmpty)
            .toList()
            .takeLast(MAX_HOPS)
            .asReversed()
        var client = peer
        var index = 0
        while (index < hops.size && trustedProxies.isTrusted(client)) {
            client = IpAddresses.parse(hops[index]) ?: break
            index++
        }
        return client
    }

    private companion object {
        const val MAX_HOPS = 32
    }
}
