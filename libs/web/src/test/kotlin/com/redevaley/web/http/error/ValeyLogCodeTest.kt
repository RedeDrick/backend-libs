package com.redevaley.web.http.error

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.LoggingEvent
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ValeyLogCodeTest {
    private val previousOrigin = ValeyLogCode.origin

    @BeforeTest
    fun setOrigin() { ValeyLogCode.origin = "users" }

    @AfterTest
    fun restoreOrigin() { ValeyLogCode.origin = previousOrigin }

    @Test
    fun `warnings and errors name the service and the class`() {
        val logger = "com.redevaley.api.users.SettingsOutboxPublisher"

        assertEquals("[VLY-USERS-SETTINGS_OUTBOX_PUBLISHER] ", codeOf(logger, Level.ERROR, "publish failed"))
        assertEquals("[VLY-USERS-SETTINGS_OUTBOX_PUBLISHER] ", codeOf("$logger\$Companion", Level.WARN, "slow"))
    }

    @Test
    fun `ordinary lines and lines that already have a code stay as they are`() {
        assertEquals("", codeOf("com.redevaley.Main", Level.INFO, "started"))
        assertEquals("", codeOf("ktor.application", Level.WARN, "[VLY-USERS-INTERNAL_ERROR] HTTP 500"))
    }

    private fun codeOf(logger: String, level: Level, message: String): String =
        ValeyLogCode().convert(LoggingEvent("test", LoggerContext().getLogger(logger), level, message, null, null))
}
