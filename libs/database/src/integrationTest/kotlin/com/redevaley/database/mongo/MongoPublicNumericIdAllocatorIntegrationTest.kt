package com.redevaley.database.mongo

import com.mongodb.MongoWriteException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.bson.Document
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MongoPublicNumericIdAllocatorIntegrationTest {
    private fun allocator(connection: MongoConnection) =
        MongoPublicNumericIdAllocator(connection.database, "users", stateId = "users", legacyKeyField = "_id")

    @Test
    fun `concurrent allocations never hand out the same public ID`(): Unit = runBlocking {
        MongoTestDatabase.open().use { connection ->
            val users = connection.database.getCollection<Document>("users")
            val allocator = allocator(connection)
            allocator.ensureIndexes()
            val owners = (1..200).map { "owner-$it" }

            val ids = owners.map { owner ->
                async(Dispatchers.IO) {
                    allocator.allocate(owner) { candidate ->
                        try {
                            users.insertOne(Document("_id", owner).append("publicId", candidate))
                            true
                        } catch (error: MongoWriteException) {
                            if (error.error.code == 11000) false else throw error
                        }
                    }
                }
            }.awaitAll()

            assertEquals(owners.size, ids.toSet().size, "duplicate public IDs: ${ids.groupBy { it }.filterValues { it.size > 1 }.keys}")
            assertTrue(ids.all(PublicNumericId::isValid))
            val reservations = connection.database.getCollection<Document>("public_id_reservations").find().toList()
            assertEquals(ids.toSet(), reservations.map { it.getString("publicId") }.toSet())
            assertEquals(owners.toSet(), reservations.map { it.getString("owner") }.toSet())
        }
    }

    @Test
    fun `a failed assignment keeps its reservation so the ID is never reused`(): Unit = runBlocking {
        MongoTestDatabase.open().use { connection ->
            val allocator = allocator(connection)
            var rejected: String? = null
            val assigned = allocator.allocate("owner-a") { candidate ->
                if (rejected == null) {
                    rejected = candidate
                    false
                } else {
                    true
                }
            }
            val reservations = connection.database.getCollection<Document>("public_id_reservations").find().toList()
            assertTrue(rejected != null && rejected != assigned)
            assertEquals(setOf(rejected, assigned), reservations.map { it.getString("publicId") }.toSet())
        }
    }

    @Test
    fun `reserveExisting refuses an ID that belongs to another owner`(): Unit = runBlocking {
        MongoTestDatabase.open().use { connection ->
            val allocator = allocator(connection)
            allocator.reserveExisting("123456", "owner-a")
            allocator.reserveExisting("123456", "owner-a")
            assertFailsWith<IllegalStateException> { allocator.reserveExisting("123456", "owner-b") }
        }
    }
}
