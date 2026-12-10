package com.redevaley.web.http.client

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

class BoundedHttpBodyTest {
    @Test
    fun `accepts response at exact byte ceiling`() {
        val body = ByteArray(64) { it.toByte() }
        assertContentEquals(body, readBoundedHttpBody(ByteArrayInputStream(body), 64))
    }

    @Test
    fun `rejects response streamed beyond byte ceiling`() {
        assertFailsWith<UpstreamBodyTooLargeException> {
            readBoundedHttpBody(ByteArrayInputStream(ByteArray(65)), 64)
        }
    }
}
