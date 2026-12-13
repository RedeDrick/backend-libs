package com.redevaley.redis.connection

import kotlinx.coroutines.future.await
import kotlinx.coroutines.runBlocking
import org.testcontainers.containers.GenericContainer
import org.testcontainers.utility.DockerImageName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class RedisConnectionIntegrationTest {
    private fun redis(): GenericContainer<*> =
        // redis:7.4.12-alpine, pinned by digest so the suite is reproducible.
        GenericContainer(DockerImageName.parse("redis@sha256:7f7d30b7fdd09467bac58198a1f166dd69789d348d4fe859cccb20e0cf287fbe"))
            .withExposedPorts(6379)
            .withCommand("redis-server", "--requirepass", "integration-only")

    @Test
    fun `connects with a password and runs commands against a real Redis`(): Unit = runBlocking {
        redis().use { container ->
            container.start()
            val uri = "redis://:integration-only@${container.host}:${container.getMappedPort(6379)}/0"
            val connection = assertNotNull(RedisConnection.open(uri))
            connection.use {
                assertTrue(it.healthy())
                it.async.set("k", "v").await()
                assertEquals("v", it.async.get("k").await())
            }
        }
    }

    @Test
    fun `reports unhealthy quickly after Redis goes away`(): Unit = runBlocking {
        val container = redis().also { it.start() }
        val connection = assertNotNull(RedisConnection.open("redis://:integration-only@${container.host}:${container.getMappedPort(6379)}/0"))
        connection.use {
            assertTrue(it.healthy())
            container.stop()
            // /ready must answer fast: a probe that hangs for Lettuce's default 60 s command
            // timeout stalls readiness checks and blue-green cut-overs.
            var healthy = true
            val elapsed = measureTime { healthy = it.healthy() }
            assertFalse(healthy)
            assertTrue(elapsed < 5.seconds, "health check took $elapsed")
        }
    }

    @Test
    fun `returns no connection when Redis is not configured or unreachable`() {
        assertNull(RedisConnection.open(null))
        assertNull(RedisConnection.open(" "))
        assertNull(RedisConnection.open("redis://127.0.0.1:1/0"))
    }
}
