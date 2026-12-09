package com.redevaley.database.mongo

import com.mongodb.MongoWriteException
import com.mongodb.client.model.Projections
import com.mongodb.client.model.Updates
import com.mongodb.kotlin.client.coroutine.MongoDatabase
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.take
import org.bson.Document

data class PublicNumericIdInventory(
    val total: Long,
    val assigned: Long,
    val legacyNumeric: Long,
    val legacyUuid: Long,
    val unsupportedIdType: Long,
)

/** Invoked only by the explicit one-off migration command; never during API startup. */
class MongoPublicNumericIdMigration(
    database: MongoDatabase,
    collectionName: String,
    stateId: String,
    private val technicalIdField: String,
) {
    private val users = database.getCollection<Document>(collectionName)
    private val allocator = MongoPublicNumericIdAllocator(database, collectionName, stateId, technicalIdField)

    suspend fun ensureUniqueIndex() {
        allocator.ensureIndexes()
        users.ensureIndex(
            name = "public_id_unique",
            keys = Document("publicId", 1),
            unique = true,
            partialFilter = Document("publicId", Document("\$type", "string")),
        )
    }

    suspend fun inventory(): PublicNumericIdInventory {
        var total = 0L
        var assigned = 0L
        var numeric = 0L
        var uuid = 0L
        var unsupported = 0L
        users.find().projection(Projections.include(technicalIdField, "publicId")).collect { document ->
            total++
            if (document.getString("publicId") != null) assigned++
            when (val id = document[technicalIdField]) {
                is String -> if (PublicNumericId.isValid(id)) numeric++ else uuid++
                else -> unsupported++
            }
        }
        return PublicNumericIdInventory(total, assigned, numeric, uuid, unsupported)
    }

    suspend fun backfill(limit: Int): Int {
        require(limit in 1..10_000)
        var changed = 0
        val missing = Document("publicId", Document("\$exists", false))
        // Record every issued alias before creating new ones. A deleted document
        // must never make its public ID available to a different owner.
        users.find().projection(Projections.include(technicalIdField, "publicId")).collect { document ->
            val owner = document[technicalIdField] as? String ?: return@collect
            if (PublicNumericId.isValid(owner)) allocator.reserveExisting(owner, owner)
            document.getString("publicId")?.let { allocator.reserveExisting(it, owner) }
        }
        // Preserve existing numeric account IDs before allocating any new alias.
        users.find(missing).projection(Projections.include(technicalIdField)).collect { document ->
            val id = document[technicalIdField] as? String ?: return@collect
            if (!PublicNumericId.isValid(id)) return@collect
            if (changed >= limit) return@collect
            val result = users.updateOne(
                Document(technicalIdField, id).append("publicId", Document("\$exists", false)),
                Updates.set("publicId", id),
            )
            changed += result.modifiedCount.toInt()
        }
        if (changed >= limit) return changed

        users.find(missing).projection(Projections.include(technicalIdField)).take(limit - changed).collect { document ->
            val id = document[technicalIdField] as? String ?: return@collect
            if (PublicNumericId.isValid(id)) return@collect
            if (users.find(Document(technicalIdField, id).append("publicId", Document("\$exists", false))).firstOrNull() == null) return@collect
            allocator.allocate(id) { candidate ->
                try {
                    val result = users.updateOne(
                        Document(technicalIdField, id).append("publicId", Document("\$exists", false)),
                        Updates.set("publicId", candidate),
                    )
                    check(result.matchedCount == 1L) { "legacy account changed while assigning public ID; retry the batch" }
                    result.modifiedCount == 1L
                } catch (error: MongoWriteException) {
                    if (error.error.code == 11000 && "public_id_unique" in error.error.message.lowercase()) false
                    else throw error
                }
            }
            changed++
        }
        return changed
    }
}
