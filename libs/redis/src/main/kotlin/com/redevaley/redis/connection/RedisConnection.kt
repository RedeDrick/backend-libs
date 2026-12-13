package com.redevaley.redis.connection

import io.lettuce.core.RedisClient
import io.lettuce.core.api.StatefulRedisConnection
import io.lettuce.core.api.async.RedisAsyncCommands
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class RedisConnection private constructor(
    private val client: RedisClient,
    private val connection: StatefulRedisConnection<String, String>,
) : AutoCloseable {
    val async: RedisAsyncCommands<String, String>
        get() = connection.async()

    /**
     * Readiness probe. Bounded by [timeout] instead of Lettuce's command timeout
     * (60 s by default), so /ready answers fast while Redis is unreachable.
     */
    suspend fun healthy(): Boolean = healthy(HEALTH_TIMEOUT)

    suspend fun healthy(timeout: Duration): Boolean = try {
        withTimeoutOrNull(timeout) { connection.async().ping().await() } == "PONG"
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        false
    }

    override fun close() {
        connection.close()
        client.shutdown()
    }

    companion object {
        private val HEALTH_TIMEOUT = 2.seconds

        fun open(uri: String?): RedisConnection? = uri?.takeIf(String::isNotBlank)?.let { value ->
            runCatching { RedisClient.create(value).let { client -> RedisConnection(client, client.connect()) } }.getOrNull()
        }
    }
}
