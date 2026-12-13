package com.redevaley.database.mongo

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.bson.Document
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MongoIndexesIntegrationTest {
    private fun indexes(connection: MongoConnection) = runBlocking {
        connection.database.getCollection<Document>("items").listIndexes().toList().associateBy { it.getString("name") }
    }

    @Test
    fun `creates a missing index and is idempotent`(): Unit = runBlocking {
        MongoTestDatabase.open().use { connection ->
            val items = connection.database.getCollection<Document>("items")
            repeat(2) {
                items.ensureIndex("name_unique", Document("name", 1), unique = true, mode = IndexReconciliationMode.VALIDATE)
            }
            val index = indexes(connection).getValue("name_unique")
            assertEquals(Document("name", 1), index.get("key", Document::class.java))
            assertTrue(index.getBoolean("unique", false))
        }
    }

    @Test
    fun `validate mode refuses an incompatible index and leaves it untouched`(): Unit = runBlocking {
        MongoTestDatabase.open().use { connection ->
            val items = connection.database.getCollection<Document>("items")
            items.ensureIndex("name_unique", Document("name", 1), unique = false, mode = IndexReconciliationMode.RECONCILE)

            assertFailsWith<IllegalStateException> {
                items.ensureIndex("name_unique", Document("name", 1), unique = true, mode = IndexReconciliationMode.VALIDATE)
            }
            assertEquals(false, indexes(connection).getValue("name_unique").getBoolean("unique", false))
        }
    }

    @Test
    fun `reconcile mode replaces an incompatible index`(): Unit = runBlocking {
        MongoTestDatabase.open().use { connection ->
            val items = connection.database.getCollection<Document>("items")
            items.ensureIndex("name_unique", Document("name", 1), unique = false, mode = IndexReconciliationMode.RECONCILE)
            items.ensureIndex("name_unique", Document("name", 1), unique = true, mode = IndexReconciliationMode.RECONCILE)

            assertTrue(indexes(connection).getValue("name_unique").getBoolean("unique", false))
        }
    }
}
