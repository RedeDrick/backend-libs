package com.redevaley.database.mongo

import kotlinx.coroutines.runBlocking
import org.bson.Document
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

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
}
