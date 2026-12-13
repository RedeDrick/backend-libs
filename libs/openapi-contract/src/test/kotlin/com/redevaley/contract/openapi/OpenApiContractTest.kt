package com.redevaley.contract.openapi

import com.redevaley.web.http.error.respondApiError
import com.redevaley.web.http.request.RequestIdPlugin
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.header
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OpenApiContractTest {
    private val sample = OpenApiContract.fromClasspath("/openapi/sample.yaml")
    private var server: EmbeddedServer<*, *>? = null

    @AfterTest
    fun stop() {
        server?.stop(0, 0)
    }

    @Test
    fun `route inventory reads the real routing tree`() {
        val operations = start { sampleRoutes(extra = true) }.second
        assertEquals(
            setOf(
                RouteOperation("GET", "/health"),
                RouteOperation("GET", "/v1/items"),
                RouteOperation("POST", "/v1/items"),
                RouteOperation("GET", "/v1/items/{id}"),
                RouteOperation("DELETE", "/v1/secret"),
                RouteOperation("GET", "/v1/files/{path}"),
                RouteOperation("GET", "/v1/opt"),
                RouteOperation("GET", "/v1/opt/{name}"),
            ),
            operations,
        )
    }

    @Test
    fun `diff reports undocumented routes and documented routes that are not served`() {
        val (_, operations) = start { sampleRoutes(extra = true) }
        val diff = sample.diff(operations - RouteOperation("POST", "/v1/items"))
        assertEquals(
            setOf(
                RouteOperation("DELETE", "/v1/secret"),
                RouteOperation("GET", "/v1/files/{path}"),
                RouteOperation("GET", "/v1/opt"),
                RouteOperation("GET", "/v1/opt/{name}"),
            ),
            diff.undocumented,
        )
        assertEquals(setOf(RouteOperation("POST", "/v1/items")), diff.missing)
    }

    @Test
    fun `path parameter names do not matter but their position does`() {
        val diff = sample.diff(setOf(
            RouteOperation("GET", "/health"),
            RouteOperation("GET", "/v1/items"),
            RouteOperation("POST", "/v1/items"),
            RouteOperation("GET", "/v1/items/{itemId}"),
        ))
        assertTrue(diff.matches, diff.describe())
    }

    @Test
    fun `sample document follows the standard`() {
        assertEquals(emptyList(), sample.lint())
    }

    @Test
    fun `lint rejects documents that break the standard`() {
        val broken = sample.text
            .replace("  /v1/items/{id}:", "  /items/{id}:")
            .replace("        '400': { \$ref: '#/components/responses/BadRequest' }\n", "        '400':\n          description: plain\n")
            .replace("      parameters:\n        - \$ref: '#/components/parameters/IdempotencyKey'\n", "")
            .replace("schema: { type: integer, minimum: 1, maximum: 100 }", "schema: { type: integer }")
            .replace("Error contract shared by every API (ADR 005).", "changed")
        val violations = OpenApiContract.parse(broken).lint()
        val expected = listOf(
            "components.schemas.ApiError differs",
            "GET /items/{id}: paths start with /v1/",
            "POST /v1/items: response 400 must use the ApiError schema",
            "POST /v1/items: mutating operation needs the Idempotency-Key",
            "GET /v1/items: query parameter 'limit' needs a maximum",
            "GET /v1/items: query parameter 'limit' needs a minimum",
        )
        expected.forEach { fragment -> assertTrue(violations.any { fragment in it }, "missing '$fragment' in $violations") }
    }

    @Test
    fun `only probes may skip 4xx responses and answer 503 with their own body`() {
        val violations = OpenApiContract.parse(sample.text.replace("      x-valey-probe: Liveness answers its own body.\n", "")).lint()
        assertTrue(violations.any { "GET /health: at least one 4xx response is required" in it }, violations.toString())
        assertTrue(violations.any { "GET /health: response 503 must use the ApiError schema" in it }, violations.toString())
    }

    @Test
    fun `public operations must say why`() {
        val violations = OpenApiContract.parse(sample.text.replace("      x-valey-public: Liveness probe used by Docker and the Gateway.\n", "")).lint()
        assertTrue(violations.any { "GET /health: public operation needs x-valey-public" in it }, violations.toString())
    }

    @Test
    fun `probe accepts a service that follows its contract`() {
        val (port, _) = start { sampleRoutes(extra = false) }
        val results = ContractProbe(sample, "http://127.0.0.1:$port").probeAll()
        assertEquals(4, results.size)
        assertTrue(results.all { it.problems.isEmpty() }, results.joinToString("\n"))
        assertEquals(listOf(200, 401, 401, 401), results.sortedBy { it.operation }.map { it.status })
    }

    @Test
    fun `probe flags undocumented statuses, bodies outside the schema and missing request IDs`() {
        val (port, _) = start {
            routing {
                get("/health") { call.respondText("""{"up":true}""", ContentType.Application.Json) }
                route("/v1/items") {
                    get { call.respond(HttpStatusCode.Unauthorized) }
                    post { call.respond(HttpStatusCode.Conflict, "") }
                }
                get("/v1/items/{id}") { call.respondApiError(HttpStatusCode.Unauthorized, "sample", "UNAUTHORIZED", "no") }
            }
        }
        val results = ContractProbe(sample, "http://127.0.0.1:$port").probeAll().associateBy { it.operation.toString() }
        assertTrue(results.getValue("GET /health").problems.any { "status" in it }, results.toString())
        assertTrue(results.getValue("GET /v1/items").problems.any { "body" in it.lowercase() }, results.toString())
        assertTrue(results.getValue("POST /v1/items").problems.any { "409" in it || "status" in it.lowercase() }, results.toString())
        assertEquals(emptyList(), results.getValue("GET /v1/items/{id}").problems)
    }

    @Test
    fun `a HEAD response is valid without the body its schema describes`() {
        val spec = OpenApiContract.parse(
            sample.text.replace("  /v1/items/{id}:\n    get:\n      operationId: getItem", "  /v1/items/{id}:\n    head:\n      operationId: getItem"),
        )
        val (port, _) = start {
            routing { head("/v1/items/{id}") { call.respond(HttpStatusCode.NotFound) } }
        }
        val result = ContractProbe(spec, "http://127.0.0.1:$port").probe(RouteOperation("HEAD", "/v1/items/{id}"))
        assertEquals(404, result.status)
        assertEquals(emptyList(), result.problems)
    }

    private fun start(module: Application.() -> Unit): Pair<Int, Set<RouteOperation>> {
        val engine = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
            install(RequestIdPlugin)
            install(ContentNegotiation) { json() }
            install(StatusPages) {
                status(HttpStatusCode.NotFound) { call, _ ->
                    call.respondApiError(HttpStatusCode.NotFound, "sample", "NOT_FOUND", "Not found")
                }
            }
            module()
        }.start(wait = false)
        server = engine
        val port = runBlocking { engine.engine.resolvedConnectors().first().port }
        return port to RouteInventory.of(engine.application)
    }

    private fun Application.sampleRoutes(extra: Boolean) {
        suspend fun io.ktor.server.application.ApplicationCall.authorized(): Boolean {
            if (request.header("Authorization") != null) return true
            respondApiError(HttpStatusCode.Unauthorized, "sample", "UNAUTHORIZED", "Credential required")
            return false
        }
        routing {
            get("/health") { call.respondText("""{"status":"UP"}""", ContentType.Application.Json) }
            route("/v1/items") {
                get { if (call.authorized()) call.respondText("[]", ContentType.Application.Json) }
                post {
                    if (!call.authorized()) return@post
                    call.receiveText()
                    call.respondText("""{"id":1,"name":"x"}""", ContentType.Application.Json, HttpStatusCode.Created)
                }
                get("/{id}") { if (call.authorized()) call.respondText("""{"id":1,"name":"x"}""", ContentType.Application.Json) }
            }
            if (extra) {
                route("/v1") {
                    delete("/secret") { call.respond(HttpStatusCode.NoContent) }
                    get("/files/{path...}") { call.respond(HttpStatusCode.NoContent) }
                    get("/opt/{name?}") { call.respond(HttpStatusCode.NoContent) }
                }
            }
        }
    }
}
