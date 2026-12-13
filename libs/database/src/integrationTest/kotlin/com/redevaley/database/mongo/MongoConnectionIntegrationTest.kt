package com.redevaley.database.mongo

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class MongoConnectionIntegrationTest {
    @Test
    fun `reports healthy against a real MongoDB`(): Unit = runBlocking {
        MongoTestDatabase.open().use { assertTrue(it.healthy()) }
    }

    @Test
    fun `reports unhealthy instead of throwing when MongoDB is unreachable`(): Unit = runBlocking {
        // Port 1 is never a MongoDB; a short selection timeout keeps the readiness probe fast.
        val config = MongoConfig("mongodb://127.0.0.1:1/?serverSelectionTimeoutMS=500&connectTimeoutMS=500", "unreachable")
        MongoConnection.open(config).use { connection ->
            var healthy = true
            val elapsed = measureTime { healthy = connection.healthy() }
            assertFalse(healthy)
            assertTrue(elapsed < 5.seconds, "health check took $elapsed")
        }
    }
}
