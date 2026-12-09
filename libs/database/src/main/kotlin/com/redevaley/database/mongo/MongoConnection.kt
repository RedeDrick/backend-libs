package com.redevaley.database.mongo

import com.mongodb.kotlin.client.coroutine.MongoClient
import com.mongodb.kotlin.client.coroutine.MongoDatabase
import org.bson.Document

data class MongoConfig(
    val uri: String,
    val database: String,
)

class MongoConnection private constructor(
    val client: MongoClient,
    val database: MongoDatabase,
) : AutoCloseable {
    suspend fun healthy(): Boolean = runCatching {
        database.runCommand(Document("ping", 1))
        true
    }.getOrDefault(false)

    override fun close() = client.close()

    companion object {
        fun open(config: MongoConfig): MongoConnection {
            val client = MongoClient.create(config.uri)
            return MongoConnection(client, client.getDatabase(config.database))
        }
    }
}
