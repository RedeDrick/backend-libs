package com.redevaley.web.http.request

import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

class RequestBodyLimitTest {
    @Test
    fun `accepts a body exactly at the configured ceiling`() {
        runBlocking {
            val body = ByteArray(64) { it.toByte() }

            assertContentEquals(body, readBoundedRequestBody(ByteReadChannel(body), body.size))
        }
    }

    @Test
    fun `rejects a chunked body after it crosses the configured ceiling`() {
        runBlocking {
            assertFailsWith<RequestBodyTooLargeException> {
                readBoundedRequestBody(ByteReadChannel(ByteArray(65)), 64)
            }
        }
    }
}
