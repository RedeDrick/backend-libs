package com.redevaley.database.mongo

import java.math.BigInteger
import java.security.SecureRandom

/** Decimal support ID. The Mongo _id remains the immutable technical account key. */
object PublicNumericId {
    private val random = SecureRandom()
    private val one = BigInteger.ONE
    private val ten = BigInteger.TEN

    fun first(digits: Int): BigInteger {
        require(digits >= 6)
        return ten.pow(digits - 1)
    }

    fun last(digits: Int): BigInteger = ten.pow(digits).subtract(one)

    fun capacity(digits: Int): BigInteger = last(digits).subtract(first(digits)).add(one)

    fun random(digits: Int): String {
        val capacity = capacity(digits)
        val candidate = generateSequence { BigInteger(capacity.bitLength(), random) }
            .first { it < capacity }
        return first(digits).add(candidate).toString()
    }

    fun isValid(value: String): Boolean = value.length >= 6 &&
        value.firstOrNull() in '1'..'9' && value.all(Char::isDigit)
}
