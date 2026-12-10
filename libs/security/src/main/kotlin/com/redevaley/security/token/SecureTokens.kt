package com.redevaley.security.token

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

object SecureTokens {
    private val random = SecureRandom()

    fun generate(): String = ByteArray(32)
        .also(random::nextBytes)
        .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

    fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    fun matches(expected: String, actual: String?): Boolean {
        return actual != null && MessageDigest.isEqual(expected.toByteArray(), actual.toByteArray())
    }

    fun parseKeyRing(value: String?): List<String> = value
        ?.split(',')
        ?.map(String::trim)
        ?.filter(String::isNotBlank)
        ?.distinct()
        .orEmpty()
}
