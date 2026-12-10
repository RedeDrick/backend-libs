package com.redevaley.security.token

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Serializable
data class ScopedServiceCredentialClaims(
    val issuer: String = INTERNAL_CREDENTIAL_ISSUER,
    val audience: String = INTERNAL_CREDENTIAL_AUDIENCE,
    val subject: String,
    val scopes: Set<String>,
    val group: String? = null,
    val instanceId: String? = null,
    val sessionId: String? = null,
    val issuedAt: Long,
    val expiresAt: Long,
    val actorId: String? = null,
    val actorType: String? = null,
    val authTime: Long? = null,
)

const val INTERNAL_CREDENTIAL_ISSUER = "redevaley-orchestrator"
const val INTERNAL_CREDENTIAL_AUDIENCE = "redevaley-internal-services"

class ScopedServiceCredentialIssuer(private val signingKey: String) {
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val json = Json { explicitNulls = false }

    init { require(signingKey.length >= 32) { "service credential signing key must contain at least 32 characters" } }

    fun issue(
        subject: String,
        scopes: Set<String>,
        ttlSeconds: Long,
        group: String? = null,
        instanceId: String? = null,
        sessionId: String? = null,
        actorId: String? = null,
        actorType: String? = null,
        authTime: Long? = null,
    ): String {
        require(subject.matches(Regex("[A-Za-z0-9._:@-]{1,128}")))
        require(scopes.isNotEmpty())
        require(ttlSeconds in 1..3_600)
        val now = Instant.now().epochSecond
        val claims = ScopedServiceCredentialClaims(
            subject = subject,
            scopes = scopes,
            group = group,
            instanceId = instanceId,
            sessionId = sessionId,
            issuedAt = now,
            expiresAt = now + ttlSeconds,
            actorId = actorId,
            actorType = actorType,
            authTime = authTime,
        )
        val payload = encoder.encodeToString(json.encodeToString(ScopedServiceCredentialClaims.serializer(), claims).toByteArray(StandardCharsets.UTF_8))
        return "$payload.${encoder.encodeToString(sign(payload))}"
    }

    private fun sign(payload: String): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(signingKey.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
        doFinal(payload.toByteArray(StandardCharsets.UTF_8))
    }
}

class ScopedServiceCredentialVerifier(
    signingKey: String,
    private val expectedIssuer: String = INTERNAL_CREDENTIAL_ISSUER,
    private val expectedAudience: String = INTERNAL_CREDENTIAL_AUDIENCE,
    previousSigningKeys: List<String> = emptyList(),
) {
    private val keys = (listOf(signingKey) + previousSigningKeys)
        .distinct()
        .map { it.toByteArray(StandardCharsets.UTF_8) }
    private val decoder = Base64.getUrlDecoder()
    private val json = Json { ignoreUnknownKeys = false; explicitNulls = false }

    init {
        require((listOf(signingKey) + previousSigningKeys).all { it.length >= 32 }) {
            "service credential signing keys must contain at least 32 characters"
        }
    }

    fun verify(token: String?, requiredScope: String): ScopedServiceCredentialClaims? =
        verify(token)?.takeIf { requiredScope in it.scopes }

    fun verify(token: String?): ScopedServiceCredentialClaims? = runCatching {
        require(!token.isNullOrBlank())
        val parts = token.split('.')
        require(parts.size == 2)
        val signature = decoder.decode(parts[1])
        require(keys.any { key -> MessageDigest.isEqual(sign(parts[0], key), signature) })
        val claims = json.decodeFromString(
            ScopedServiceCredentialClaims.serializer(),
            String(decoder.decode(parts[0]), StandardCharsets.UTF_8),
        )
        val now = Instant.now().epochSecond
        require(claims.issuer == expectedIssuer)
        require(claims.audience == expectedAudience)
        require(claims.issuedAt <= now + MAX_CLOCK_SKEW_SECONDS)
        require(claims.expiresAt > now)
        require(claims.scopes.isNotEmpty())
        require(claims.subject.matches(Regex("[A-Za-z0-9._:@-]{1,128}")))
        claims
    }.getOrNull()

    private fun sign(payload: String, key: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(payload.toByteArray(StandardCharsets.UTF_8))
    }

    private companion object {
        const val MAX_CLOCK_SKEW_SECONDS = 30L
    }
}

enum class InternalCredentialType { SCOPED, EMERGENCY }

data class InternalPrincipal(
    val type: InternalCredentialType,
    val subject: String,
    val scopes: Set<String>,
    val claims: ScopedServiceCredentialClaims? = null,
)

sealed interface InternalCredentialResult {
    data class Authenticated(val principal: InternalPrincipal) : InternalCredentialResult
    data object Missing : InternalCredentialResult
    data object Ambiguous : InternalCredentialResult
    data object Invalid : InternalCredentialResult
}

/**
 * Verifies the two deliberately distinct internal credential transports.
 * The emergency key is accepted only from X-Internal-Token; an invalid scoped
 * bearer is never retried as an emergency credential.
 */
class InternalCredentialVerifier(
    signingKey: String,
    private val emergencyKey: String,
    previousSigningKeys: List<String> = emptyList(),
) {
    private val scoped = ScopedServiceCredentialVerifier(signingKey, previousSigningKeys = previousSigningKeys)

    fun verify(
        emergencyCredential: String?,
        scopedCredential: String?,
        requiredScope: String?,
    ): InternalCredentialResult {
        if (!emergencyCredential.isNullOrBlank() && !scopedCredential.isNullOrBlank()) {
            return InternalCredentialResult.Ambiguous
        }
        if (!emergencyCredential.isNullOrBlank()) {
            return if (SecureTokens.matches(emergencyKey, emergencyCredential)) {
                InternalCredentialResult.Authenticated(
                    InternalPrincipal(InternalCredentialType.EMERGENCY, "internal-emergency", setOf("admin")),
                )
            } else InternalCredentialResult.Invalid
        }
        if (!scopedCredential.isNullOrBlank()) {
            val claims = scoped.verify(scopedCredential)
                ?: return InternalCredentialResult.Invalid
            if (requiredScope != null && requiredScope !in claims.scopes) {
                return InternalCredentialResult.Invalid
            }
            return InternalCredentialResult.Authenticated(
                InternalPrincipal(InternalCredentialType.SCOPED, claims.subject, claims.scopes, claims),
            )
        }
        return InternalCredentialResult.Missing
    }
}
