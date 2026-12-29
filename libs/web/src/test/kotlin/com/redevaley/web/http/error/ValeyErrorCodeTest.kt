package com.redevaley.web.http.error

import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ValeyErrorCodeTest {
    @Test
    fun `code names the origin and the reason`() {
        assertEquals("VLY-USERS-USER_NOT_FOUND", ValeyErrorCode.of("users", "USER_NOT_FOUND"))
        assertEquals("VLY-SITE_LOJA-HTTP_404", ValeyErrorCode.of("site-loja", "http 404"))
        assertEquals("VLY-UNKNOWN-UNKNOWN", ValeyErrorCode.of("", "--"))
    }

    @Test
    fun `error body keeps the old reason and adds the full code`() = testService {
        val response = client.get("/known")

        response.assertError(HttpStatusCode.NotFound, "ITEM_NOT_FOUND")
        assertEquals("Item not found", response.apiError().message)
    }

    @Test
    fun `errors that ktor answers alone also get a code`() = testService {
        client.get("/nowhere").assertError(HttpStatusCode.NotFound, "ROUTE_NOT_FOUND")
        client.post("/known").assertError(HttpStatusCode.MethodNotAllowed, "METHOD_NOT_ALLOWED")
        client.get("/empty").assertError(HttpStatusCode.ServiceUnavailable, "SERVICE_UNAVAILABLE")
        client.post("/items") { setBody("plain text") }.assertError(HttpStatusCode.UnsupportedMediaType, "UNSUPPORTED_MEDIA_TYPE")
    }

    @Test
    fun `an error response with its own body is not replaced`() = testService {
        val response = client.get("/own-body")

        assertEquals("not ready", response.bodyAsText())
        assertNull(response.headers[ValeyErrorCode.HEADER])
    }

    private fun testService(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application {
            install(ContentNegotiation) { json() }
            install(StatusPages) {
                valeyStatusFallbacks("sample")
                exception<Throwable> { call, _ ->
                    call.respondApiError(HttpStatusCode.InternalServerError, "sample", "INTERNAL_ERROR", "Internal server error")
                }
            }
            routing {
                get("/known") { call.respondApiError(HttpStatusCode.NotFound, "sample", "ITEM_NOT_FOUND", "Item not found") }
                get("/empty") { call.respond(HttpStatusCode.ServiceUnavailable) }
                get("/own-body") { call.respondText("not ready", status = HttpStatusCode.ServiceUnavailable) }
                post("/items") { call.respond(call.receive<Map<String, String>>()) }
            }
        }
        block()
    }

    private suspend fun HttpResponse.apiError(): ApiError = Json.decodeFromString(bodyAsText())

    private suspend fun HttpResponse.assertError(expected: HttpStatusCode, reason: String) {
        assertEquals(expected, status)
        val error = apiError()
        assertEquals(reason, error.error)
        assertEquals("VLY-SAMPLE-$reason", error.code)
        assertEquals(error.code, headers[ValeyErrorCode.HEADER])
    }
}
