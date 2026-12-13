package com.redevaley.database.mongo

import com.mongodb.client.model.Updates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.bson.Document
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.flow.firstOrNull

class MongoTransactionRunnerIntegrationTest {
    @Test
    fun `commits every write of a successful block`(): Unit = runBlocking {
        MongoTestDatabase.open().use { connection ->
            val items = connection.database.getCollection<Document>("items")
            items.insertOne(Document("_id", "seed")) // collections must exist before a multi-document transaction
            MongoTransactionRunner(connection.client).execute { session ->
                items.insertOne(session, Document("_id", "a"))
                items.insertOne(session, Document("_id", "b"))
            }
            assertEquals(3, items.countDocuments())
        }
    }

    @Test
    fun `aborts every write when the block fails`(): Unit = runBlocking {
        MongoTestDatabase.open().use { connection ->
            val items = connection.database.getCollection<Document>("items")
            items.insertOne(Document("_id", "seed"))
            assertFailsWith<IllegalStateException> {
                MongoTransactionRunner(connection.client).execute { session ->
                    items.insertOne(session, Document("_id", "a"))
                    error("business rule rejected the operation")
                }
            }
            assertEquals(1, items.countDocuments())
        }
    }

    @Test
    fun `concurrent transactions on the same document all commit after transient write conflicts`(): Unit = runBlocking {
        MongoTestDatabase.open().use { connection ->
            val counters = connection.database.getCollection<Document>("counters")
            counters.insertOne(Document("_id", "shared").append("value", 0))
            val runner = MongoTransactionRunner(connection.client)
            (1..24).map {
                async(Dispatchers.IO) {
                    runner.execute { session ->
                        val current = counters.find(session, Document("_id", "shared")).firstOrNull()!!.getInteger("value")
                        counters.updateOne(session, Document("_id", "shared"), Updates.set("value", current + 1))
                    }
                }
            }.awaitAll()
            assertEquals(24, counters.find(Document("_id", "shared")).firstOrNull()!!.getInteger("value"))
        }
    }

    @Test
    fun `business failures are never retried`(): Unit = runBlocking {
        MongoTestDatabase.open().use { connection ->
            val items = connection.database.getCollection<Document>("items")
            items.insertOne(Document("_id", "seed"))
            var attempts = 0
            assertFailsWith<IllegalStateException> {
                MongoTransactionRunner(connection.client).execute { _ ->
                    attempts++
                    error("rejected")
                }
            }
            assertEquals(1, attempts)
        }
    }
}
