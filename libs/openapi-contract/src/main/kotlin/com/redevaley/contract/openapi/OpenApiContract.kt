package com.redevaley.contract.openapi

import io.swagger.v3.core.util.Json
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.Operation
import io.swagger.v3.oas.models.PathItem
import io.swagger.v3.oas.models.media.Schema
import io.swagger.v3.oas.models.parameters.Parameter
import io.swagger.v3.oas.models.responses.ApiResponse
import io.swagger.v3.parser.OpenAPIV3Parser
import io.swagger.v3.parser.core.models.ParseOptions
import java.nio.file.Files
import java.nio.file.Path

/** Difference between the routes a service answers and the operations its spec documents. */
data class RouteDiff(val undocumented: Set<RouteOperation>, val missing: Set<RouteOperation>) {
    val matches: Boolean get() = undocumented.isEmpty() && missing.isEmpty()

    fun describe(): String = buildString {
        if (undocumented.isNotEmpty()) {
            appendLine("Routes served but not in the OpenAPI spec:")
            undocumented.sorted().forEach { appendLine("  - $it") }
        }
        if (missing.isNotEmpty()) {
            appendLine("Operations in the OpenAPI spec that the service does not serve:")
            missing.sorted().forEach { appendLine("  - $it") }
        }
    }
}

/**
 * A service OpenAPI document plus the checks of the Rede Valey API standard (ADR 010).
 *
 * The document is OpenAPI 3.0.x YAML. [lint] enforces the standard on the document itself;
 * [diff] compares it with the real routes from [RouteInventory]; [ResponseContract] validates
 * real responses against it.
 */
class OpenApiContract private constructor(val text: String, val model: OpenAPI) {

    /** Every documented operation, with path templates as written in the spec. */
    fun operations(): Set<RouteOperation> = model.paths.orEmpty().flatMap { (path, item) ->
        item.readOperationsMap().keys.map { RouteOperation(it.name, path) }
    }.toSortedSet()

    fun operation(operation: RouteOperation): Operation? =
        model.paths?.get(operation.path)?.readOperationsMap()?.get(PathItem.HttpMethod.valueOf(operation.method))

    /**
     * Compares documented operations with [served] routes. Path parameter names are ignored
     * (`/users/{id}` equals `/users/{uuid}`) so a rename in Kotlin does not break the build,
     * but the number and position of parameters must match. HEAD routes that Ktor answers
     * implicitly through GET are not required in the spec.
     */
    fun diff(served: Set<RouteOperation>, ignore: Set<RouteOperation> = emptySet()): RouteDiff {
        val documented = operations()
        val documentedKeys = documented.associateBy { it.key() }
        val servedKeys = (served - ignore).associateBy { it.key() }
        val undocumented = servedKeys.filterKeys { it !in documentedKeys }.values.toSortedSet()
        val missing = documentedKeys.filterKeys { it !in servedKeys }.values.toSortedSet()
        return RouteDiff(undocumented, missing)
    }

    /** Violations of the API standard (ADR 010). Empty means the document conforms. */
    fun lint(): List<String> = OpenApiStandard(model).violations()

    companion object {
        private const val CANONICAL = "/com/redevaley/contract/openapi/valey-components.yaml"

        /** Loads a spec from the classpath (for example `/openapi/users.yaml`). */
        fun fromClasspath(resource: String): OpenApiContract {
            val stream = OpenApiContract::class.java.getResourceAsStream(resource)
                ?: error("OpenAPI document $resource not found on the classpath")
            return parse(stream.use { it.readBytes().decodeToString() }, resource)
        }

        fun fromPath(path: Path): OpenApiContract = parse(Files.readString(path), path.toString())

        fun parse(text: String, source: String = "inline"): OpenApiContract {
            val options = ParseOptions().apply {
                isResolve = true
                isResolveFully = false
            }
            val result = OpenAPIV3Parser().readContents(text, null, options)
            val messages = result.messages.orEmpty()
            val model = result.openAPI
            require(model != null && messages.isEmpty()) {
                "Invalid OpenAPI document $source:\n" + messages.joinToString("\n") { "  - $it" }
            }
            return OpenApiContract(text, model)
        }

        /** The canonical shared components every service copies (ApiError, headers, responses). */
        fun canonicalComponents(): OpenAPI {
            val text = OpenApiContract::class.java.getResourceAsStream(CANONICAL)!!.use { it.readBytes().decodeToString() }
            val document = """
                |openapi: 3.0.3
                |info: {title: canonical, version: '1'}
                |paths: {}
                |""".trimMargin() + text
            return OpenAPIV3Parser().readContents(document, null, ParseOptions()).openAPI
        }
    }
}

private fun RouteOperation.key(): String =
    method + " " + path.split('/').joinToString("/") { if (it.startsWith('{')) "{}" else it }

/** The rules of ADR 010, applied to one document. */
internal class OpenApiStandard(private val model: OpenAPI) {
    private val violations = mutableListOf<String>()

    fun violations(): List<String> {
        checkInfo()
        checkCanonicalComponents()
        val operationIds = mutableMapOf<String, String>()
        model.paths.orEmpty().forEach { (path, item) ->
            item.readOperationsMap().forEach { (method, operation) ->
                val where = "${method.name} $path"
                operation.operationId?.let { id ->
                    operationIds.put(id, where)?.let { violations += "$where: operationId '$id' also used by $it" }
                }
                checkOperation(where, path, method, item, operation)
            }
        }
        return violations
    }

    private fun checkInfo() {
        if (!model.openapi.orEmpty().startsWith("3.0.")) violations += "openapi must be 3.0.x (found ${model.openapi})"
        if (model.info?.version.isNullOrBlank()) violations += "info.version is required"
        if (model.info?.title.isNullOrBlank()) violations += "info.title is required"
    }

    private fun checkCanonicalComponents() {
        val canonical = OpenApiContract.canonicalComponents().components
        val local = model.components
        fun compare(kind: String, expected: Map<String, Any>?, actual: Map<String, Any>?) {
            expected.orEmpty().forEach { (name, value) ->
                val mine = actual?.get(name)
                if (mine == null) {
                    violations += "components.$kind.$name is required (copy it from valey-components.yaml)"
                } else if (Json.pretty(mine) != Json.pretty(value)) {
                    violations += "components.$kind.$name differs from valey-components.yaml"
                }
            }
        }
        compare("schemas", canonical.schemas, local?.schemas)
        compare("headers", canonical.headers, local?.headers)
        compare("parameters", canonical.parameters, local?.parameters)
        compare("responses", canonical.responses, local?.responses)
    }

    private fun checkOperation(where: String, path: String, method: PathItem.HttpMethod, item: PathItem, operation: Operation) {
        if (operation.operationId.isNullOrBlank()) violations += "$where: operationId is required"
        if (operation.summary.isNullOrBlank()) violations += "$where: summary is required"
        if (operation.tags.isNullOrEmpty()) violations += "$where: at least one tag is required"
        checkVersion(where, path, operation)
        checkSecurity(where, operation)
        checkResponses(where, operation)
        checkIdempotency(where, method, item, operation)
        checkBounds(where, item, operation)
    }

    private fun checkVersion(where: String, path: String, operation: Operation) {
        val versioned = path.startsWith("/v1/") || path == "/v1"
        if (!versioned && operation.extension(UNVERSIONED).isNullOrBlank()) {
            violations += "$where: paths start with /v1/; otherwise declare $UNVERSIONED with the reason"
        }
    }

    private fun checkSecurity(where: String, operation: Operation) {
        val effective = operation.security ?: model.security
        if (effective == null) {
            violations += "$where: security must be declared (use [] plus $PUBLIC for public routes)"
        } else if (effective.isEmpty() || effective.all { it.isEmpty() }) {
            if (operation.extension(PUBLIC).isNullOrBlank()) violations += "$where: public operation needs $PUBLIC with the reason"
        }
    }

    private fun checkResponses(where: String, operation: Operation) {
        val responses = operation.responses.orEmpty()
        if (responses.keys.none { it.startsWith("2") || it.startsWith("3") || it == "101" }) {
            violations += "$where: at least one success response is required"
        }
        // Liveness/readiness probes answer their own body on 503 and take no input.
        val probe = !operation.extension(PROBE).isNullOrBlank()
        if (!probe && responses.keys.none { it.startsWith("4") }) violations += "$where: at least one 4xx response is required"
        responses.filterKeys { it.startsWith("4") || it.startsWith("5") && !(probe && it == "503") }.forEach { (status, response) ->
            if (!response.isApiError(model)) violations += "$where: response $status must use the ApiError schema"
        }
    }

    private fun checkIdempotency(where: String, method: PathItem.HttpMethod, item: PathItem, operation: Operation) {
        if (method !in MUTATING) return
        val hasKey = (item.parameters.orEmpty() + operation.parameters.orEmpty()).any {
            val resolved = it.resolve(model)
            resolved?.name.equals("Idempotency-Key", ignoreCase = true) && resolved?.`in` == "header"
        }
        if (!hasKey && operation.extension(IDEMPOTENCY).isNullOrBlank()) {
            violations += "$where: mutating operation needs the Idempotency-Key header or $IDEMPOTENCY explaining why not"
        }
    }

    private fun checkBounds(where: String, item: PathItem, operation: Operation) {
        (item.parameters.orEmpty() + operation.parameters.orEmpty()).mapNotNull { it.resolve(model) }
            .filter { it.`in` == "query" && it.name in PAGINATION_PARAMETERS }
            .forEach { parameter ->
                val schema = parameter.schema
                if (schema?.maximum == null) violations += "$where: query parameter '${parameter.name}' needs a maximum"
                if (schema?.minimum == null) violations += "$where: query parameter '${parameter.name}' needs a minimum"
            }
    }

    private companion object {
        const val UNVERSIONED = "x-valey-unversioned"
        const val PUBLIC = "x-valey-public"
        const val IDEMPOTENCY = "x-valey-idempotency"
        const val PROBE = "x-valey-probe"
        // PUT and DELETE are idempotent by HTTP semantics; POST and PATCH must say how retries are safe.
        val MUTATING = setOf(PathItem.HttpMethod.POST, PathItem.HttpMethod.PATCH)
        val PAGINATION_PARAMETERS = setOf("limit", "size", "pageSize", "page", "offset")
    }
}

private fun ApiResponse.isApiError(model: OpenAPI): Boolean {
    val response = resolve(model) ?: return false
    val schema: Schema<*>? = response.content?.get("application/json")?.schema
    return schema?.`$ref` == "#/components/schemas/ApiError"
}

private fun ApiResponse.resolve(model: OpenAPI): ApiResponse? =
    `$ref`?.let { model.components?.responses?.get(it.substringAfterLast('/')) } ?: this

private fun Parameter.resolve(model: OpenAPI): Parameter? =
    `$ref`?.let { model.components?.parameters?.get(it.substringAfterLast('/')) } ?: this

private fun Operation.extension(name: String): String? = extensions?.get(name)?.toString()
