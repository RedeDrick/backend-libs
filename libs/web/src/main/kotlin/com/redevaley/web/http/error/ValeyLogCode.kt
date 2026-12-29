package com.redevaley.web.http.error

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.pattern.ClassicConverter
import ch.qos.logback.classic.spi.ILoggingEvent

/**
 * The `%vly` word of logback.xml: puts a Valey code in front of every warning and error in the log, so a
 * failure outside a request (a job, an event consumer) can be located too. The reason is the class that
 * logged it: `SettingsOutboxPublisher` in Users becomes `[VLY-USERS-SETTINGS_OUTBOX_PUBLISHER]`.
 */
class ValeyLogCode : ClassicConverter() {
    override fun convert(event: ILoggingEvent): String {
        val hasOwnCode = event.formattedMessage.orEmpty().startsWith("[${ValeyErrorCode.PREFIX}-")
        if (!event.level.isGreaterOrEqual(Level.WARN) || hasOwnCode) return ""
        val source = event.loggerName.substringAfterLast('.').substringBefore('$')
        return "[${ValeyErrorCode.of(origin, source.replace(WORD_BOUNDARY, "_"))}] "
    }

    companion object {
        private val WORD_BOUNDARY = Regex("(?<=[a-z0-9])(?=[A-Z])")

        /** The service this process runs; set when its error handling is installed. */
        @Volatile
        var origin: String = "api"
            internal set
    }
}
