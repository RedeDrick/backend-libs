package com.redevaley.security.jwt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

class JwtServiceRotationTest {
    private val previousSecret = "previous-jwt-secret-000000000000000000"
    private val currentSecret = "current-jwt-secret-0000000000000000000"

    @Test
    fun `rotated service verifies previous tokens and issues current tokens`() {
        val previous = JwtService(JwtConfig(previousSecret, 60, "issuer", "audience"))
        val rotated = JwtService(
            JwtConfig(currentSecret, 60, "issuer", "audience", listOf(previousSecret)),
        )
        val current = JwtService(JwtConfig(currentSecret, 60, "issuer", "audience"))

        assertEquals("user-1", rotated.parse(previous.create("user-1")).subject)
        assertEquals("user-2", current.parse(rotated.create("user-2")).subject)
        assertFails { previous.parse(rotated.create("user-3")) }
    }
}
