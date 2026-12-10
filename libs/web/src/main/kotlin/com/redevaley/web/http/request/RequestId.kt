package com.redevaley.web.http.request

import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createApplicationPlugin
import io.ktor.util.AttributeKey
import java.util.UUID

const val RequestIdHeader = "X-Request-ID"
const val CorrelationIdHeader = "X-Correlation-ID"

private val RequestIdKey = AttributeKey<String>("redevaley.request-id")
private val CorrelationIdKey = AttributeKey<String>("redevaley.correlation-id")
private val TraceIdPattern = Regex("[A-Za-z0-9._:-]{8,128}")

fun ApplicationCall.requestId(): String? = attributes.getOrNull(RequestIdKey)
fun ApplicationCall.correlationId(): String? = attributes.getOrNull(CorrelationIdKey)

val RequestIdPlugin = createApplicationPlugin("RequestId") {
    onCall { call ->
        val value = call.request.headers[RequestIdHeader]?.trim()?.takeIf(TraceIdPattern::matches)
            ?: UUID.randomUUID().toString()
        val correlationId = call.request.headers[CorrelationIdHeader]?.trim()?.takeIf(TraceIdPattern::matches)
            ?: value
        call.attributes.put(RequestIdKey, value)
        call.attributes.put(CorrelationIdKey, correlationId)
        call.response.headers.append(RequestIdHeader, value)
        call.response.headers.append(CorrelationIdHeader, correlationId)
    }
}
