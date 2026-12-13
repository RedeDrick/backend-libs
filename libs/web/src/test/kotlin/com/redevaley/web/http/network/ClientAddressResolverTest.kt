package com.redevaley.web.http.network

import java.net.InetAddress
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClientAddressResolverTest {
    private val cloudflare = "173.245.48.0/20"
    private val traefik = "172.18.0.5"

    private fun resolver(vararg trusted: String) = ClientAddressResolver(TrustedProxies(trusted.toList()))

    @Test
    fun `forwarded headers from an untrusted peer are ignored`() {
        val result = resolver(traefik).resolve("198.51.100.7", listOf("1.1.1.1"))
        assertEquals("198.51.100.7", result.clientIp)
        assertFalse(result.peerIsTrustedProxy)
    }

    @Test
    fun `left-most forwarded entries written by the client are never used`() {
        // Client sent "X-Forwarded-For: 6.6.6.6"; Traefik appended the client's real address.
        assertEquals("203.0.113.9", resolver(traefik).resolve(traefik, listOf("6.6.6.6, 203.0.113.9")).clientIp)
    }

    @Test
    fun `walks through every trusted hop of the Cloudflare then Traefik chain`() {
        val result = resolver(traefik, cloudflare).resolve(traefik, listOf("6.6.6.6, 203.0.113.9, 173.245.48.10"))
        assertEquals("203.0.113.9", result.clientIp)
        assertTrue(result.peerIsTrustedProxy)
    }

    @Test
    fun `when only Traefik is trusted the Cloudflare edge is the client`() {
        assertEquals("173.245.48.10", resolver(traefik).resolve(traefik, listOf("203.0.113.9, 173.245.48.10")).clientIp)
    }

    @Test
    fun `repeated header lines are read as one list in order`() {
        assertEquals("203.0.113.9", resolver(traefik).resolve(traefik, listOf("6.6.6.6", "203.0.113.9")).clientIp)
    }

    @Test
    fun `a malformed hop stops the walk at the last proven address`() {
        assertEquals(traefik, resolver(traefik).resolve(traefik, listOf("1.1.1.1, evil.example")).clientIp)
        assertEquals(traefik, resolver(traefik).resolve(traefik, listOf("1.1.1.1, 999.1.1.1")).clientIp)
        assertEquals(traefik, resolver(traefik).resolve(traefik, listOf("1.1.1.1, ${"9".repeat(80)}")).clientIp)
    }

    @Test
    fun `without forwarded headers a trusted peer is the client`() {
        assertEquals(traefik, resolver(traefik).resolve(traefik, emptyList()).clientIp)
    }

    @Test
    fun `hops with ports and IPv6 are normalized`() {
        assertEquals("203.0.113.9", resolver(traefik).resolve(traefik, listOf("203.0.113.9:5678")).clientIp)
        assertEquals("2001:db8:0:0:0:0:0:1", resolver(traefik).resolve(traefik, listOf("[2001:db8::1]:443")).clientIp)
        assertEquals("203.0.113.9", resolver(traefik).resolve(traefik, listOf("::ffff:203.0.113.9")).clientIp)
    }

    @Test
    fun `IPv6 CIDR blocks are honored`() {
        val result = resolver(traefik, "2400:cb00::/32").resolve(traefik, listOf("2001:db8::9, 2400:cb00:1::1"))
        assertEquals("2001:db8:0:0:0:0:0:9", result.clientIp)
    }

    @Test
    fun `a non literal peer is never trusted`() {
        val result = resolver("localhost").resolve("localhost", listOf("6.6.6.6"))
        assertEquals("localhost", result.clientIp)
        assertFalse(result.peerIsTrustedProxy)
    }

    @Test
    fun `hostnames are trusted through forward lookups refreshed by the lifecycle`() {
        var traefikAddress = "172.18.0.5"
        var dnsDown = false
        val proxies = TrustedProxies(listOf("traefik")) { name ->
            if (dnsDown) throw UnknownHostException(name)
            assertEquals("traefik", name)
            listOf(InetAddress.ofLiteral(traefikAddress))
        }
        val resolver = ClientAddressResolver(proxies)
        assertEquals("172.18.0.5", resolver.resolve("172.18.0.5", listOf("203.0.113.9")).clientIp, "not resolved yet")

        proxies.refresh()
        assertEquals("203.0.113.9", resolver.resolve("172.18.0.5", listOf("203.0.113.9")).clientIp)

        dnsDown = true
        proxies.refresh()
        assertEquals("203.0.113.9", resolver.resolve("172.18.0.5", listOf("203.0.113.9")).clientIp, "keeps last good lookup")

        dnsDown = false
        traefikAddress = "172.18.0.9" // container recreated
        proxies.refresh()
        assertEquals("203.0.113.9", resolver.resolve("172.18.0.9", listOf("203.0.113.9")).clientIp)
        assertEquals("172.18.0.5", resolver.resolve("172.18.0.5", listOf("203.0.113.9")).clientIp)
    }

    @Test
    fun `unresolved names are reported so the owner can warn at startup`() {
        val proxies = TrustedProxies(listOf("10.0.0.1", "api-gateway")) { emptyList() }
        assertTrue(proxies.needsRefresh)
        assertEquals(listOf("api-gateway"), proxies.unresolvedNames)
        proxies.refresh()
        assertEquals(listOf("api-gateway"), proxies.unresolvedNames)
        assertFalse(TrustedProxies(listOf("10.0.0.1")).needsRefresh)
    }

    @Test
    fun `the startup error names the setting`() {
        val error = assertFailsWith<IllegalArgumentException> { TrustedProxies(listOf("bad host!"), source = "TRUSTED_PROXY_HOSTS") }
        assertTrue("TRUSTED_PROXY_HOSTS" in error.message.orEmpty())
    }

    @Test
    fun `invalid trusted proxy entries fail fast`() {
        assertFailsWith<IllegalArgumentException> { TrustedProxies(listOf("10.0.0.0/33")) }
        assertFailsWith<IllegalArgumentException> { TrustedProxies(listOf("10.0.0.0/abc")) }
        assertFailsWith<IllegalArgumentException> { TrustedProxies(listOf("bad host!")) }
    }

    @Test
    fun `ip parsing never accepts legacy or ambiguous forms`() {
        assertNull(IpAddresses.parse("1.2.3"))
        assertNull(IpAddresses.parse("0x7f.0.0.1"))
        assertNull(IpAddresses.parse("01.2.3.4"))
        assertNull(IpAddresses.parse("unknown"))
        assertEquals("10.1.2.3", IpAddresses.parse("10.1.2.3")?.let(IpAddresses::canonical))
    }

    @Test
    fun `cidr matching respects partial byte prefixes`() {
        val network = requireNotNull(IpNetwork.parseOrNull("172.16.0.0/12"))
        assertTrue(network.contains(InetAddress.ofLiteral("172.31.255.255")))
        assertFalse(network.contains(InetAddress.ofLiteral("172.32.0.0")))
        assertFalse(network.contains(InetAddress.ofLiteral("::1")))
    }
}
