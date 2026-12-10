package com.redevaley.web.http.client

import java.io.InputStream
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets

const val DEFAULT_INTERNAL_HTTP_RESPONSE_LIMIT_BYTES: Int = 256 * 1024

class UpstreamBodyTooLargeException(maximumBytes: Int) : RuntimeException(
    "Upstream response exceeds the configured limit of $maximumBytes bytes",
)

fun boundedUtf8BodyHandler(
    maximumBytes: Int = DEFAULT_INTERNAL_HTTP_RESPONSE_LIMIT_BYTES,
): HttpResponse.BodyHandler<String> {
    require(maximumBytes > 0)
    return HttpResponse.BodyHandler { info ->
        val declaredLength = info.headers().firstValueAsLong("Content-Length")
        if (declaredLength.isPresent && declaredLength.asLong > maximumBytes) {
            throw UpstreamBodyTooLargeException(maximumBytes)
        }
        HttpResponse.BodySubscribers.mapping(HttpResponse.BodySubscribers.ofInputStream()) { input ->
            input.use { readBoundedHttpBody(it, maximumBytes).toString(StandardCharsets.UTF_8) }
        }
    }
}

internal fun readBoundedHttpBody(input: InputStream, maximumBytes: Int): ByteArray {
    require(maximumBytes > 0)
    val body = input.readNBytes(maximumBytes + 1)
    if (body.size > maximumBytes) throw UpstreamBodyTooLargeException(maximumBytes)
    return body
}
