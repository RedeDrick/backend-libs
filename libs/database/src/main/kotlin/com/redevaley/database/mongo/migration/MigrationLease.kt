package com.redevaley.database.mongo.migration

import com.mongodb.ErrorCategory
import com.mongodb.MongoWriteException
import com.mongodb.client.model.UpdateOptions
import com.mongodb.client.model.Updates
import com.mongodb.kotlin.client.coroutine.MongoDatabase
import org.bson.Document
import org.bson.conversions.Bson
import java.util.Date
import kotlin.time.Duration

/**
 * Lets one replica of a service migrate at a time. It lives in MongoDB, not in Redis, because Redis is
 * optional in the services and the lock must fail together with the data it protects. Expiry uses the
 * server's clock, so replicas with different clocks agree, and a crashed holder frees it by itself.
 */
internal class MigrationLease(
    database: MongoDatabase,
    private val service: String,
    private val owner: String,
    private val duration: Duration,
) {
    private val locks = database.getCollection<Document>(COLLECTION)

    /** Takes the lease, or renews it when this owner already has it. False while another owner holds it. */
    suspend fun acquire(): Boolean {
        ensureDocument()
        val free = Document("\$expr", Document("\$lt", listOf("\$expiresAt", "\$\$NOW")))
        val available = Document("_id", service).append("\$or", listOf(Document("owner", owner), free))
        return locks.updateOne(available, listOf<Bson>(claim())).matchedCount == 1L
    }

    /** The conditional update above cannot create the document: MongoDB refuses `$expr` in an upsert. */
    private suspend fun ensureDocument() {
        try {
            locks.updateOne(Document("_id", service), Updates.setOnInsert("expiresAt", Date(0)), UpdateOptions().upsert(true))
        } catch (error: MongoWriteException) {
            // Another replica created it at the same moment.
            if (error.error.category != ErrorCategory.DUPLICATE_KEY) throw error
        }
    }

    /** Renews only a lease that is still ours; a lost one means another replica took over. */
    suspend fun renew(): Boolean =
        locks.updateOne(Document("_id", service).append("owner", owner), listOf<Bson>(claim())).matchedCount == 1L

    suspend fun release() {
        locks.updateOne(
            Document("_id", service).append("owner", owner),
            Updates.combine(Updates.unset("owner"), Updates.set("expiresAt", Date(0))),
        )
    }

    private fun claim() = Document(
        "\$set",
        Document("owner", owner)
            .append("expiresAt", Document("\$add", listOf("\$\$NOW", duration.inWholeMilliseconds))),
    )

    private companion object {
        const val COLLECTION = "schema_migration_locks"
    }
}
