package com.redevaley.security.jwt

import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Keys
import java.security.MessageDigest
import java.time.Instant
import java.util.Date

data class JwtConfig(
    val secret: String,
    val ttlSeconds: Long,
    val issuer: String? = null,
    val audience: String? = null,
    val previousSecrets: List<String> = emptyList(),
)

data class JwtPrincipal(
    val subject: String,
    val claims: Map<String, Any?>,
    val issuedAt: Long?,
    val expiresAt: Long?,
)

class JwtService(config: JwtConfig) {
    private val signingKey = Keys.hmacShaKeyFor(
        MessageDigest.getInstance("SHA-256").digest(config.secret.toByteArray()),
    )
    private val ttlSeconds = config.ttlSeconds

    private val issuer = config.issuer
    private val audience = config.audience
    private val parsers = (listOf(config.secret) + config.previousSecrets)
        .distinct()
        .map { secret ->
            val key = Keys.hmacShaKeyFor(MessageDigest.getInstance("SHA-256").digest(secret.toByteArray()))
            Jwts.parser()
                .verifyWith(key)
                .apply { issuer?.let { value -> requireIssuer(value) }; audience?.let { value -> requireAudience(value) } }
                .build()
        }

    fun create(subject: String, claims: Map<String, Any?> = emptyMap()): String = Jwts.builder()
        .subject(subject)
        .claims(claims)
        .apply { issuer?.let { value -> this.issuer(value) }; audience?.let { value -> this.audience().add(value) } }
        .issuedAt(Date())
        .expiration(Date.from(Instant.now().plusSeconds(ttlSeconds)))
        .signWith(signingKey)
        .compact()

    fun parse(token: String): JwtPrincipal = parsers.firstNotNullOfOrNull { parser ->
        runCatching { parser.parseSignedClaims(token).payload }.getOrNull()
    }
        .let { it ?: throw IllegalArgumentException("JWT signature is invalid") }
        .let {
            JwtPrincipal(
                subject = it.subject,
                claims = it.entries.associate { entry -> entry.key to entry.value },
                issuedAt = it.issuedAt?.time,
                expiresAt = it.expiration?.time,
            )
        }
}
