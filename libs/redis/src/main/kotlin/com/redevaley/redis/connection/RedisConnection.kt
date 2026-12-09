package com.redevaley.redis.connection

import io.lettuce.core.RedisClient
import io.lettuce.core.api.StatefulRedisConnection
import io.lettuce.core.api.async.RedisAsyncCommands
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class RedisConnection private constructor(
    private val client: RedisClient,
    private val connection: StatefulRedisConnection<String, String>,
) : AutoCloseable {
    val async: RedisAsyncCommands<String, String>
        get() = connection.async()

    suspend fun healthy(): Boolean = withContext(Dispatchers.IO) {
        runCatching { connection.sync().ping() == "PONG" }.getOrDefault(false)
    }

    override fun close() {
        connection.close()
        client.shutdown()
    }

    companion object {
        fun open(uri: String?): RedisConnection? = uri?.takeIf(String::isNotBlank)?.let { value ->
            runCatching { RedisClient.create(value).let { client -> RedisConnection(client, client.connect()) } }.getOrNull()
        }
    }
}
