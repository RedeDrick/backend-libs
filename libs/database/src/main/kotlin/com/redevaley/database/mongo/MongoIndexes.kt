package com.redevaley.database.mongo

import com.mongodb.client.model.IndexOptions
import com.mongodb.kotlin.client.coroutine.MongoCollection
import kotlinx.coroutines.flow.toList
import org.bson.Document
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

suspend fun MongoCollection<Document>.ensureIndex(
    name: String,
    keys: Document,
    unique: Boolean = false,
    partialFilter: Document? = null,
    mode: IndexReconciliationMode = IndexReconciliationMode.fromEnvironment(),
) {
    val indexes = listIndexes().toList()
    val compatible = indexes.any { index ->
        index.get("key", Document::class.java) == keys &&
            index.getBoolean("unique", false) == unique &&
            index.get("partialFilterExpression", Document::class.java) == partialFilter
    }
    if (compatible) return

    val conflicting = indexes
        .filter { index ->
            index.getString("name") != "_id_" &&
                (index.getString("name") == name || index.get("key", Document::class.java) == keys)
        }
    if (conflicting.isNotEmpty() && mode == IndexReconciliationMode.VALIDATE) {
        error(
            "Incompatible MongoDB index for ${namespace.fullName}: expected name=$name keys=$keys " +
                "unique=$unique partialFilter=$partialFilter; existing=${conflicting.joinToString()}",
        )
    }

    conflicting.forEach { index ->
        val existingName = index.getString("name")
        check(existingName != "_id_") { "The MongoDB _id index is immutable" }
        indexLogger.warning(
            "Reconciling MongoDB index on ${namespace.fullName}: dropping $existingName definition=$index " +
                "before creating name=$name keys=$keys unique=$unique partialFilter=$partialFilter",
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
    runCatching { createIndex(keys, options) }.getOrElse { cause ->
        throw IllegalStateException(
            "Failed to create MongoDB index '$name' on ${namespace.fullName} with keys=$keys unique=$unique partialFilter=$partialFilter",
            cause,
        )
    }
}
