package com.redevaley.database.mongo.migration

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import com.mongodb.kotlin.client.coroutine.MongoCollection
import com.mongodb.kotlin.client.coroutine.MongoDatabase
import kotlinx.coroutines.flow.toList
import org.bson.Document
import org.bson.conversions.Bson
import java.security.MessageDigest

/**
 * One versioned change to stored data. Indexes stay with `ensureIndex`.
 *
 * [definition] is a plain sentence of what the migration does. Its checksum is stored when the migration
 * is applied, so rewriting an applied migration fails instead of being ignored: write a new version.
 *
 * [batch] has to be idempotent. It may run again after a crash, and the previous version of the service
 * may still be writing old documents while it runs.
 */
class MongoMigration(
    val version: String,
    val definition: String,
    /** Documents that still need the change. Zero means it is done, even if this database never recorded it. */
    val remaining: suspend (MongoDatabase) -> Long,
    val batch: suspend (MigrationBatch) -> MigrationStep,
) {
    val checksum: String = MessageDigest.getInstance("SHA-256")
        .digest("$version\n$definition".toByteArray())
        .joinToString("") { "%02x".format(it) }

    init {
        require(version.matches(VERSION)) { "migration version must look like 0001_short_name: $version" }
        require(definition.isNotBlank()) { "migration $version needs a definition" }
    }

    companion object {
        private val VERSION = Regex("[0-9]{4}_[a-z0-9_]{1,80}")

        /**
         * Changes every document of [collection] that matches [outdated], in `_id` order.
         * [change] returns the update of one document, or null to leave it as it is.
         */
        fun backfill(
            version: String,
            definition: String,
            collection: String,
            outdated: Bson,
            change: (Document) -> Bson?,
        ) = MongoMigration(
            version,
            definition,
            remaining = { it.getCollection<Document>(collection).countDocuments(outdated) },
            batch = { it.backfill(collection, outdated, change) },
        )
    }
}

/** [cursor] is what the previous step returned, also after a restart; null on the first step of a pass. */
data class MigrationBatch(val database: MongoDatabase, val cursor: Any?, val limit: Int)

/** [cursor] must be a value MongoDB can store. [done] ends the pass over the collection. */
data class MigrationStep(val changed: Long, val cursor: Any?, val done: Boolean)

private suspend fun MigrationBatch.backfill(name: String, outdated: Bson, change: (Document) -> Bson?): MigrationStep {
    val collection: MongoCollection<Document> = database.getCollection(name)
    val next = cursor?.let { Filters.and(outdated, Filters.gt("_id", it)) } ?: outdated
    val documents = collection.find(next).sort(Sorts.ascending("_id")).limit(limit).toList()
    var changed = 0L
    for (document in documents) {
        val update = change(document) ?: continue
        // Repeats the filter: someone may have migrated or changed this document since it was read.
        changed += collection.updateOne(Filters.and(Filters.eq("_id", document["_id"]), outdated), update).modifiedCount
    }
    return MigrationStep(changed, documents.lastOrNull()?.get("_id") ?: cursor, done = documents.size < limit)
}
