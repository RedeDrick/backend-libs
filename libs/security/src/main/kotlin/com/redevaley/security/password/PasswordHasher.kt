package com.redevaley.security.password

import org.mindrot.jbcrypt.BCrypt

interface PasswordHasher {
    fun hash(password: String): String
    fun verify(password: String, hash: String?): Boolean
}

class BCryptPasswordHasher(private val rounds: Int = 12) : PasswordHasher {
    override fun hash(password: String): String = BCrypt.hashpw(password, BCrypt.gensalt(rounds))

    override fun verify(password: String, hash: String?): Boolean = try {
        !hash.isNullOrBlank() && hash.startsWith("$2") && BCrypt.checkpw(password, hash)
    } catch (_: IllegalArgumentException) {
        false
    }
}
