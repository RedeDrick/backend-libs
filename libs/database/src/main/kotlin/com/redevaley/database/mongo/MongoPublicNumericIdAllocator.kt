package com.redevaley.database.mongo

import com.mongodb.MongoWriteException
import com.mongodb.client.model.FindOneAndUpdateOptions
import com.mongodb.client.model.Projections
import com.mongodb.client.model.Sorts
import com.mongodb.client.model.Updates
import com.mongodb.kotlin.client.coroutine.MongoDatabase
import kotlinx.coroutines.flow.firstOrNull
import org.bson.Document
import java.math.BigInteger

/**
 * A reservation document permanently claims each ID for one owner. A failed
 * record insert leaves its reservation intact, so the ID is never reused.
 */
class MongoPublicNumericIdAllocator(
    database: MongoDatabase,
    collectionName: String,
    private val stateId: String,
    private val legacyKeyField: String,
) {
    private val users = database.getCollection<Document>(collectionName)
    private val state = database.getCollection<Document>("public_id_state")
    private val reservations = database.getCollection<Document>("public_id_reservations")

    suspend fun ensureIndexes() {
        reservations.ensureIndex(
            name = "public_id_reservation_scan",
            keys = Document("scope", 1).append("publicId", 1),
        )
    }

    suspend fun reserveExisting(id: String, owner: String) {
        val key = "$stateId:$id"
        try {
            reservations.insertOne(Document("_id", key).append("scope", stateId).append("publicId", id).append("owner", owner))
        } catch (error: MongoWriteException) {
            if (error.error.code != 11000) throw error
            check(reservations.find(Document("_id", key)).firstOrNull()?.getString("owner") == owner) {
                "public ID $id is reserved for another record"
            }
        }
    }

    suspend fun allocate(owner: String, tryAssign: suspend (String) -> Boolean): String {
        while (true) {
            val digits = currentDigits()
            repeat(64) {
                val candidate = PublicNumericId.random(digits)
                if (isFreeOfLegacyId(candidate) && reserve(candidate, owner) && tryAssign(candidate)) return candidate
            }

            var next = PublicNumericId.first(digits)
            val end = PublicNumericId.last(digits)
            var assigned: String? = null
            reservations.find(Document("scope", stateId).append("publicId", Document("\$regex", "^[1-9][0-9]{${digits - 1}}\$")))
                .projection(Projections.include("publicId"))
                .sort(Sorts.ascending("publicId"))
                .firstOrNull { document ->
                    val occupied = document.getString("publicId")?.toBigIntegerOrNull() ?: return@firstOrNull false
                    while (next < occupied && next <= end) {
                        val candidate = next.toString()
                        next = next.add(BigInteger.ONE)
                        if (isFreeOfLegacyId(candidate) && reserve(candidate, owner) && tryAssign(candidate)) {
                            assigned = candidate
                            return@firstOrNull true
                        }
                    }
                    if (next == occupied) next = next.add(BigInteger.ONE)
                    false
                }
            assigned?.let { return it }
            while (next <= end) {
                val candidate = next.toString()
                next = next.add(BigInteger.ONE)
                if (isFreeOfLegacyId(candidate) && reserve(candidate, owner) && tryAssign(candidate)) return candidate
            }

            // A legacy numeric _id without publicId can occupy a candidate.
            // Do not claim that the range is exhausted until it is backfilled.
            val allocated = reservations.countDocuments(Document("scope", stateId).append("publicId", Document("\$regex", "^[1-9][0-9]{${digits - 1}}\$")))
            check(BigInteger.valueOf(allocated) == PublicNumericId.capacity(digits)) {
                "numeric legacy account IDs must be backfilled before expanding the public ID range"
            }
            state.findOneAndUpdate(
                Document("_id", stateId).append("digits", digits),
                Updates.set("digits", digits + 1),
                FindOneAndUpdateOptions(),
            )
        }
    }

    private suspend fun reserve(id: String, owner: String): Boolean {
        val existing = users.find(Document("publicId", id))
            .projection(Projections.include(legacyKeyField)).firstOrNull()
        if (existing != null) {
            reserveExisting(id, checkNotNull(existing.getString(legacyKeyField)))
            return false
        }
        return try {
            reservations.insertOne(Document("_id", "$stateId:$id").append("scope", stateId).append("publicId", id).append("owner", owner))
            true
        } catch (error: MongoWriteException) {
            if (error.error.code == 11000) false else throw error
        }
    }

    private suspend fun isFreeOfLegacyId(candidate: String): Boolean =
        users.find(Document(legacyKeyField, candidate)).projection(Projections.include(legacyKeyField)).firstOrNull() == null

    private suspend fun currentDigits(): Int {
        state.find(Document("_id", stateId)).firstOrNull()?.getInteger("digits")?.let { return it }
        try {
            state.insertOne(Document("_id", stateId).append("digits", 6))
        } catch (error: MongoWriteException) {
            if (error.error.code != 11000) throw error
        }
        return checkNotNull(state.find(Document("_id", stateId)).firstOrNull()?.getInteger("digits"))
    }
}
