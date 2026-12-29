package com.redevaley.web.http.error

import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.server.plugins.ContentTransformationException
import io.ktor.server.plugins.statuspages.StatusPagesConfig

/**
 * Gives a Valey code to the errors Ktor answers by itself with an empty body: a path or method that no
 * route serves, a content type the route cannot read. A response that already has a body is left alone.
 * From here on the warnings and errors in the log also carry [service] as their origin ([ValeyLogCode]).
 */
fun StatusPagesConfig.valeyStatusFallbacks(service: String) {
    ValeyLogCode.origin = service
    exception<ContentTransformationException> { call, _ ->
        call.respondApiError(HttpStatusCode.UnsupportedMediaType, service, "UNSUPPORTED_MEDIA_TYPE", "Content type is not supported")
    }
    FALLBACKS.forEach { (status, fallback) ->
        status(status) {
            if (content is OutgoingContent.NoContent) call.respondApiError(status, service, fallback.reason, fallback.message)
        }
    }
}

private class Fallback(val reason: String, val message: String)

private val FALLBACKS = mapOf(
    HttpStatusCode.BadRequest to Fallback("INVALID_REQUEST", "Request is malformed"),
    HttpStatusCode.Unauthorized to Fallback("UNAUTHORIZED", "A valid credential is required"),
    HttpStatusCode.Forbidden to Fallback("FORBIDDEN", "This credential cannot do this"),
    HttpStatusCode.NotFound to Fallback("ROUTE_NOT_FOUND", "No route serves this path"),
    HttpStatusCode.MethodNotAllowed to Fallback("METHOD_NOT_ALLOWED", "This path does not accept this method"),
    HttpStatusCode.NotAcceptable to Fallback("NOT_ACCEPTABLE", "None of the accepted formats is available"),
    HttpStatusCode.PayloadTooLarge to Fallback("REQUEST_BODY_TOO_LARGE", "Request body is too large"),
    HttpStatusCode.UnsupportedMediaType to Fallback("UNSUPPORTED_MEDIA_TYPE", "Content type is not supported"),
    HttpStatusCode.InternalServerError to Fallback("INTERNAL_ERROR", "Internal server error"),
    HttpStatusCode.ServiceUnavailable to Fallback("SERVICE_UNAVAILABLE", "Service is temporarily unavailable"),
)
