package com.redevaley.web.http.network

import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ClientAddressCallsTest {
    private fun serve(resolver: ClientAddressResolver, check: (ipFor: (String?) -> String) -> Unit) {
        val server = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
            routing { get("/ip") { call.respondText(call.resolveClientAddress(resolver).clientIp) } }
        }.start(wait = false)
        try {
            val port = runBlocking { server.engine.resolvedConnectors().first().port }
            val client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()
            check { forwardedFor ->
                val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/ip"))
                forwardedFor?.let { request.header("X-Forwarded-For", it) }
                client.send(request.build(), HttpResponse.BodyHandlers.ofString()).body()
            }
        } finally {
            server.stop(0, 0)
        }
    }

    @Test
    fun `a trusted literal peer is matched on a real Netty connection and the client cannot spoof`() {
        serve(ClientAddressResolver(TrustedProxies(listOf("127.0.0.1")))) { ipFor ->
            assertEquals("203.0.113.9", ipFor("6.6.6.6, 203.0.113.9"))
            assertEquals("127.0.0.1", ipFor(null))
        }
    }

    @Test
    fun `an untrusted peer is the client whatever it forwards`() {
        serve(ClientAddressResolver(TrustedProxies(listOf("10.0.0.0/8")))) { ipFor ->
            assertEquals("127.0.0.1", ipFor("203.0.113.9"))
        }
    }

    @Test
    fun `explicit addresses must be IP literals`() {
        assertEquals("203.0.113.9", explicitClientAddress(" 203.0.113.9 "))
        assertEquals("2001:db8:0:0:0:0:0:1", explicitClientAddress("2001:db8::1"))
        assertNull(explicitClientAddress(null))
        assertNull(explicitClientAddress("203.0.113.9, 6.6.6.6"))
        assertNull(explicitClientAddress("evil.example"))
        assertNull(explicitClientAddress("<script>"))
    }
}
