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

class MongoIndexesTtlTextAndRetireIntegrationTest {
    private fun indexes(connection: MongoConnection) = runBlocking {
        connection.database.getCollection<Document>("items").listIndexes().toList().associateBy { it.getString("name") }
    }

    @Test
    fun `ttl index is created, idempotent, and a different ttl is a conflict`(): Unit = runBlocking {
        MongoTestDatabase.open().use { connection ->
            val items = connection.database.getCollection<Document>("items")
            repeat(2) {
                items.ensureIndex("purge_ttl", Document("purgeAt", 1), expireAfterSeconds = 0, mode = IndexReconciliationMode.VALIDATE)
            }
            assertEquals(0L, (indexes(connection).getValue("purge_ttl")["expireAfterSeconds"] as Number).toLong())

            assertFailsWith<IllegalStateException> {
                items.ensureIndex("purge_ttl", Document("purgeAt", 1), expireAfterSeconds = 60, mode = IndexReconciliationMode.VALIDATE)
            }
            items.ensureIndex("purge_ttl", Document("purgeAt", 1), expireAfterSeconds = 60, mode = IndexReconciliationMode.RECONCILE)
            assertEquals(60L, (indexes(connection).getValue("purge_ttl")["expireAfterSeconds"] as Number).toLong())
        }
    }

    @Test
    fun `text index created by createIndex validates against the declaration`(): Unit = runBlocking {
        MongoTestDatabase.open().use { connection ->
            val items = connection.database.getCollection<Document>("items")
            val fields = Document("id", "text").append("displayName", "text").append("tags", "text")
            items.createIndex(
                com.mongodb.client.model.Indexes.compoundIndex(
                    com.mongodb.client.model.Indexes.text("id"),
                    com.mongodb.client.model.Indexes.text("displayName"),
                    com.mongodb.client.model.Indexes.text("tags"),
                ),
                com.mongodb.client.model.IndexOptions().name("search_v3"),
            )
            items.ensureIndex("search_v3", fields, mode = IndexReconciliationMode.VALIDATE)

            assertFailsWith<IllegalStateException> {
                items.ensureIndex("search_v3", Document("id", "text"), mode = IndexReconciliationMode.VALIDATE)
            }
        }
    }

    @Test
    fun `retireIndex leaves the index in validate, drops it in reconcile, and ignores a missing one`(): Unit = runBlocking {
        MongoTestDatabase.open().use { connection ->
            val items = connection.database.getCollection<Document>("items")
            items.retireIndex("never_existed", IndexReconciliationMode.RECONCILE)
            items.ensureIndex("old_v1", Document("name", 1), mode = IndexReconciliationMode.RECONCILE)

            items.retireIndex("old_v1", IndexReconciliationMode.VALIDATE)
            assertTrue("old_v1" in indexes(connection))

            items.retireIndex("old_v1", IndexReconciliationMode.RECONCILE)
            assertTrue("old_v1" !in indexes(connection))
            assertFailsWith<IllegalArgumentException> { items.retireIndex("_id_", IndexReconciliationMode.RECONCILE) }
        }
    }
}
