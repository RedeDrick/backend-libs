package com.redevaley.web.http.request

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.install
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class RequestIdTest {
    @Test
    fun `correlation id defaults to request id`() = testApplication {
        application {
            install(RequestIdPlugin)
            routing { get("/") { call.respond(HttpStatusCode.OK) } }
        }

        val response = client.get("/") { header(RequestIdHeader, "request-1234") }

        assertEquals("request-1234", response.headers[RequestIdHeader])
        assertEquals("request-1234", response.headers[CorrelationIdHeader])
    }

    @Test
    fun `valid correlation id is preserved independently`() = testApplication {
        application {
            install(RequestIdPlugin)
            routing { get("/") { call.respond(HttpStatusCode.OK) } }
        }

        val response = client.get("/") {
            header(RequestIdHeader, "request-1234")
            header(CorrelationIdHeader, "correlation-5678")
        }

        assertEquals("request-1234", response.headers[RequestIdHeader])
        assertEquals("correlation-5678", response.headers[CorrelationIdHeader])
        assertNotNull(response.headers[CorrelationIdHeader])
    }
}
