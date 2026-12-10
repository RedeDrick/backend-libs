package com.redevaley.web.http.security

import com.redevaley.security.token.InternalCredentialResult
import com.redevaley.security.token.InternalCredentialVerifier
import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall

fun ApplicationCall.verifyInternalCredential(
    verifier: InternalCredentialVerifier,
    requiredScope: String,
): InternalCredentialResult {
    val bearer = request.headers[HttpHeaders.Authorization]
        ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
        ?.substringAfter(' ')
        ?.trim()
    return verifier.verify(
        emergencyCredential = request.headers["X-Internal-Token"],
        scopedCredential = bearer,
        requiredScope = requiredScope,
    )
}
