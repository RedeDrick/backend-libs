package com.redevaley.web.http.error

import com.redevaley.core.metadata.BuildMetadata
import com.redevaley.web.http.request.requestId
import com.redevaley.web.http.request.correlationId
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.respond
import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
data class ApiError(
    val error: String,
    val message: String,
    val status: Int,
    val service: String,
    val version: String,
    val commit: String,
    val runtimeInstance: String,
    val requestId: String? = null,
    val correlationId: String? = null,
    val method: String,
    val path: String,
    val timestamp: String,
    val retryable: Boolean,
    val details: Map<String, String> = emptyMap(),
)

suspend fun ApplicationCall.respondApiError(
    status: HttpStatusCode,
    service: String,
    code: String,
    message: String,
    details: Map<String, String> = emptyMap(),
    retryable: Boolean = status in RETRYABLE_STATUSES,
) {
    val build = BuildMetadata.current()
    respond(
        status,
        ApiError(
            error = code,
            message = message,
            status = status.value,
            service = service,
            version = build.version,
            commit = build.commit,
            runtimeInstance = System.getenv("POD_NAME") ?: System.getenv("HOSTNAME") ?: "local",
            requestId = requestId(),
            correlationId = correlationId(),
            method = request.httpMethod.value,
            path = request.path(),
            timestamp = Instant.now().toString(),
            retryable = retryable,
            details = details,
        ),
    )
}

private val RETRYABLE_STATUSES = setOf(
    HttpStatusCode.TooManyRequests,
    HttpStatusCode.BadGateway,
    HttpStatusCode.ServiceUnavailable,
    HttpStatusCode.GatewayTimeout,
)
