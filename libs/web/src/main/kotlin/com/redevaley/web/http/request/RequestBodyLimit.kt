package com.redevaley.web.http.request

import io.ktor.http.HttpHeaders
import io.ktor.server.request.path
import io.ktor.server.application.createApplicationPlugin
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream

const val DEFAULT_JSON_REQUEST_BODY_LIMIT_BYTES: Int = 2 * 1024 * 1024

class RequestBodyTooLargeException(val maximumBytes: Int) : RuntimeException(
    "Request body exceeds the configured limit of $maximumBytes bytes",
)

class RequestBodyLimitConfig {
    var maximumBytes: Int = DEFAULT_JSON_REQUEST_BODY_LIMIT_BYTES
    var streamedPathPatterns: Set<Regex> = emptySet()
}

val RequestBodyLimit = createApplicationPlugin(
    name = "RequestBodyLimit",
    createConfiguration = ::RequestBodyLimitConfig,
) {
    val maximumBytes = pluginConfig.maximumBytes.also { require(it > 0) }
    onCallReceive { call, _ ->
        if (pluginConfig.streamedPathPatterns.any { it.matches(call.request.path()) }) return@onCallReceive
        val declaredLength = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (declaredLength != null && declaredLength > maximumBytes) {
            throw RequestBodyTooLargeException(maximumBytes)
        }
        transformBody { body -> ByteReadChannel(readBoundedRequestBody(body, maximumBytes)) }
    }
}

internal suspend fun readBoundedRequestBody(channel: ByteReadChannel, maximumBytes: Int): ByteArray {
    require(maximumBytes > 0)
    val output = ByteArrayOutputStream(minOf(maximumBytes, 8_192))
    val buffer = ByteArray(8_192)
    while (true) {
        val read = channel.readAvailable(buffer)
        if (read < 0) break
        if (read == 0) continue
        if (output.size() + read > maximumBytes) throw RequestBodyTooLargeException(maximumBytes)
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}
