package com.redevaley.web.http.error

/**
 * The Rede Valey error code: `VLY-<ORIGIN>-<REASON>`, for example `VLY-USERS-USER_NOT_FOUND`.
 *
 * ORIGIN is the service that failed and REASON is the stable code of the failure in that service.
 * The catalog of every code lives in `backend/docs/errors`.
 */
object ValeyErrorCode {
    const val PREFIX = "VLY"
    const val HEADER = "X-Valey-Code"

    private val UNSAFE = Regex("[^A-Z0-9_]+")

    fun of(service: String, reason: String): String = "$PREFIX-${part(service)}-${part(reason)}"

    private fun part(value: String): String = value.uppercase().replace(UNSAFE, "_").trim('_').ifEmpty { "UNKNOWN" }
}
