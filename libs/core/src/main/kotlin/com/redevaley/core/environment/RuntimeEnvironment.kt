package com.redevaley.core.environment

enum class RuntimeEnvironment {
    DEVELOPMENT,
    STAGING,
    PRODUCTION;

    companion object {
        fun parse(value: String): RuntimeEnvironment = entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
            ?: throw IllegalArgumentException("Unknown runtime environment: '$value'")

        fun parseOrDefault(value: String?): RuntimeEnvironment = value?.takeIf(String::isNotBlank)?.let(::parse) ?: DEVELOPMENT
    }
}
