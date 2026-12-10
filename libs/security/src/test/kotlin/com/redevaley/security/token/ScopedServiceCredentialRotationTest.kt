package com.redevaley.security.token

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ScopedServiceCredentialRotationTest {
    private val previousKey = "previous-service-signing-key-000000000000"
    private val currentKey = "current-service-signing-key-0000000000000"

    @Test
    fun `rotated verifier accepts previous key only during overlap`() {
        val token = ScopedServiceCredentialIssuer(previousKey).issue("sw-game-1", setOf("maps:read"), 60)

        val claims = ScopedServiceCredentialVerifier(
            currentKey,
            previousSigningKeys = listOf(previousKey),
        ).verify(token, "maps:read")

        assertNotNull(claims)
        assertEquals("sw-game-1", claims.subject)
        assertNull(ScopedServiceCredentialVerifier(currentKey).verify(token))
    }

    @Test
    fun `rotated issuer always signs with current key`() {
        val token = ScopedServiceCredentialIssuer(currentKey).issue("gateway", setOf("admin"), 60)

        assertNotNull(ScopedServiceCredentialVerifier(currentKey).verify(token))
        assertNull(ScopedServiceCredentialVerifier(previousKey).verify(token))
    }
}
