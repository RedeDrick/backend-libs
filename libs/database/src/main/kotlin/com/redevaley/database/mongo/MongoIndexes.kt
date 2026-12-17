package com.redevaley.database.mongo

import com.mongodb.client.model.IndexOptions
import com.mongodb.kotlin.client.coroutine.MongoCollection
import kotlinx.coroutines.flow.toList
import org.bson.Document
import java.util.concurrent.TimeUnit
import java.util.logging.Logger

enum class IndexReconciliationMode {
    VALIDATE,
    RECONCILE;

    companion object {
        fun fromEnvironment(value: String? = System.getenv("MONGO_INDEX_RECONCILIATION_MODE")): IndexReconciliationMode =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) } ?: VALIDATE
    }
}

private val indexLogger = Logger.getLogger("com.redevaley.database.mongo.indexes")

/**
 * Creates the index when it is missing and checks an existing one against the declaration.
 *
 * - [expireAfterSeconds]: TTL index. A different TTL on the same keys is a conflict.
 * - Text indexes: declare text fields with the value `"text"` in [keys] (for example
 *   `Document("id", "text").append("displayName", "text")`). MongoDB stores them as
 *   `_fts`/`_ftsx` plus `weights`, and the comparison uses that stored form.
 *
 * In VALIDATE mode a conflict fails startup and nothing is changed. In RECONCILE mode the
 * conflicting index is dropped and recreated.
 */
suspend fun MongoCollection<Document>.ensureIndex(
    name: String,
    keys: Document,
    unique: Boolean = false,
    partialFilter: Document? = null,
    expireAfterSeconds: Long? = null,
    mode: IndexReconciliationMode = IndexReconciliationMode.fromEnvironment(),
) {
    val declaration = IndexDeclaration(keys, unique, partialFilter, expireAfterSeconds)
    val indexes = listIndexes().toList()
    if (indexes.any(declaration::matches)) return

    val storedKeys = declaration.storedKeys()
    val conflicting = indexes
        .filter { index ->
            index.getString("name") != "_id_" &&
                (index.getString("name") == name || index.get("key", Document::class.java) == storedKeys)
        }
    if (conflicting.isNotEmpty() && mode == IndexReconciliationMode.VALIDATE) {
        error(
            "Incompatible MongoDB index for ${namespace.fullName}: expected name=$name $declaration; " +
                "existing=${conflicting.joinToString()}",
        )
    }

    conflicting.forEach { index ->
        val existingName = index.getString("name")
        check(existingName != "_id_") { "The MongoDB _id index is immutable" }
        indexLogger.warning(
            "Reconciling MongoDB index on ${namespace.fullName}: dropping $existingName definition=$index " +
                "before creating name=$name $declaration",
        )
        runCatching { dropIndex(existingName) }.getOrElse { cause ->
            throw IllegalStateException(
                "Failed to drop incompatible MongoDB index '$existingName' on ${namespace.fullName}",
                cause,
            )
        }
    }

    val options = IndexOptions().name(name).unique(unique)
    partialFilter?.let(options::partialFilterExpression)
    expireAfterSeconds?.let { options.expireAfter(it, TimeUnit.SECONDS) }
    runCatching { createIndex(keys, options) }.getOrElse { cause ->
        throw IllegalStateException(
            "Failed to create MongoDB index '$name' on ${namespace.fullName} with $declaration",
            cause,
        )
    }
}

/**
 * Retires an index that a newer declaration replaced (for example `cdn_asset_search_v2`).
 *
 * Absent: nothing to do. VALIDATE: logs that it is still there and leaves it, so a deploy in
 * VALIDATE never changes indexes. RECONCILE: drops it, and a failed drop fails startup
 * instead of being swallowed.
 */
suspend fun MongoCollection<Document>.retireIndex(
    name: String,
    mode: IndexReconciliationMode = IndexReconciliationMode.fromEnvironment(),
) {
    require(name != "_id_") { "The MongoDB _id index is immutable" }
    if (listIndexes().toList().none { it.getString("name") == name }) return
    if (mode == IndexReconciliationMode.VALIDATE) {
        indexLogger.warning("Obsolete MongoDB index '$name' on ${namespace.fullName} is still present; RECONCILE drops it")
        return
    }
    indexLogger.warning("Retiring obsolete MongoDB index '$name' on ${namespace.fullName}")
    runCatching { dropIndex(name) }.getOrElse { cause ->
        throw IllegalStateException("Failed to drop obsolete MongoDB index '$name' on ${namespace.fullName}", cause)
    }
}

internal data class IndexDeclaration(
    val keys: Document,
    val unique: Boolean,
    val partialFilter: Document?,
    val expireAfterSeconds: Long?,
) {
    private val textFields: List<String> = keys.entries.filter { it.value == TEXT }.map { it.key }

    /** The `key` document MongoDB reports for this declaration in `listIndexes`. */
    fun storedKeys(): Document {
        if (textFields.isEmpty()) return keys
        val stored = Document()
        var textAdded = false
        for ((field, direction) in keys) {
            if (direction == TEXT) {
                if (!textAdded) {
                    stored.append("_fts", TEXT).append("_ftsx", 1)
                    textAdded = true
                }
            } else {
                stored.append(field, direction)
            }
        }
        return stored
    }

    fun matches(index: Document): Boolean =
        index.get("key", Document::class.java) == storedKeys() &&
            index.getBoolean("unique", false) == unique &&
            index.get("partialFilterExpression", Document::class.java) == partialFilter &&
            (index.get("expireAfterSeconds") as? Number)?.toLong() == expireAfterSeconds &&
            textWeightsMatch(index)

    private fun textWeightsMatch(index: Document): Boolean {
        val weights = index.get("weights", Document::class.java)
        return textFields.isEmpty() ||
            (weights != null && weights.keys == textFields.toSet() && weights.values.all { (it as? Number)?.toInt() == 1 })
    }

    override fun toString(): String =
        "keys=$keys unique=$unique partialFilter=$partialFilter expireAfterSeconds=$expireAfterSeconds"

    private companion object {
        const val TEXT = "text"
    }
}
