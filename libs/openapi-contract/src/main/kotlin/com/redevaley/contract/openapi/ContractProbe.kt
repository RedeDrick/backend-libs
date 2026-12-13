package com.redevaley.contract.openapi

import io.swagger.v3.oas.models.media.Schema
import io.swagger.v3.oas.models.parameters.Parameter
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

/** One probed operation and what was wrong with its response. */
data class ProbeResult(val operation: RouteOperation, val requestPath: String, val status: Int, val problems: List<String>) {
    override fun toString(): String = "$operation -> $status ($requestPath)" +
        if (problems.isEmpty()) "" else problems.joinToString(prefix = "\n      ", separator = "\n      ")
}

/**
 * Calls every documented operation of a running service and validates each real response
 * against the spec. The probe is the anonymous, hostile caller: no credential, placeholder
 * path parameters and an empty JSON object as body. Whatever the service answers (200, 400,
 * 401, 404...) must be documented for that operation, carry `X-Request-ID` and match the
 * schema, which is what makes error responses follow ADR 005 on every route.
 *
 * Use it only against a local test server with synthetic data, never against production.
 */
class ContractProbe(
    private val contract: OpenApiContract,
    private val baseUrl: String,
    private val headers: Map<String, String> = emptyMap(),
    private val timeout: Duration = DEFAULT_TIMEOUT,
) {
    private val responses = ResponseContract(contract)
    private val client = HttpClient.newBuilder()
        .proxy(HttpClient.Builder.NO_PROXY)
        .connectTimeout(timeout)
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    /** Probes every documented operation except [skip]; returns one result per operation. */
    fun probeAll(skip: Set<RouteOperation> = emptySet()): List<ProbeResult> =
        contract.operations().filter { it !in skip }.map(::probe)

    fun probe(operation: RouteOperation): ProbeResult {
        val documented = contract.operation(operation) ?: error("$operation is not documented")
        val pathItem = contract.model.paths[operation.path]!!
        val parameters = (pathItem.parameters.orEmpty() + documented.parameters.orEmpty()).map { it.resolved() }
        val path = buildPath(operation.path, parameters)
        val request = HttpRequest.newBuilder(URI(baseUrl.trimEnd('/') + path)).timeout(timeout)
        val body = documented.requestBody?.let { requestBody ->
            val content = requestBody.`$ref`?.let { ref -> contract.model.components.requestBodies[ref.substringAfterLast('/')]?.content }
                ?: requestBody.content
            if (content?.containsKey("application/json") == true) "{}" else null
        }
        if (body != null) request.header("Content-Type", "application/json")
        headers.forEach { (name, value) -> request.header(name, value) }
        request.header("X-Request-ID", "contract-probe-" + operation.hashCode().toUInt().toString(HEX))
        val publisher = body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody()
        val response = client.send(request.method(operation.method, publisher).build(), HttpResponse.BodyHandlers.ofString())
        val problems = responses.validate(operation.method, path, response.statusCode(), response.headers().map(), response.body()).toMutableList()
        if (response.headers().firstValue("X-Request-ID").isEmpty) problems += "response has no X-Request-ID header"
        return ProbeResult(operation, path, response.statusCode(), problems)
    }

    private fun buildPath(template: String, parameters: List<Parameter>): String {
        val byName = parameters.associateBy { it.name }
        val path = Regex("\\{([^}]+)}").replace(template) { match ->
            val name = match.groupValues[1]
            encode(sample(byName[name]?.example ?: byName[name]?.schema))
        }
        val query = parameters.filter { it.`in` == "query" && it.required == true }
            .joinToString("&") { "${encode(it.name)}=${encode(sample(it.example ?: it.schema))}" }
        return if (query.isEmpty()) path else "$path?$query"
    }

    private fun sample(source: Any?): String = when (source) {
        null -> "contract-probe"
        is Schema<*> -> source.example?.toString() ?: source.enum?.firstOrNull()?.toString() ?: when {
            source.type == "integer" || source.type == "number" -> (source.minimum ?: 1).toString()
            source.format == "uuid" -> "00000000-0000-4000-8000-000000000001"
            source.type == "boolean" -> "true"
            else -> "contract-probe"
        }
        else -> source.toString()
    }

    private fun Parameter.resolved(): Parameter =
        `$ref`?.let { contract.model.components.parameters[it.substringAfterLast('/')] } ?: this

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")

    private companion object {
        val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(10)
        const val HEX = 16
    }
}
