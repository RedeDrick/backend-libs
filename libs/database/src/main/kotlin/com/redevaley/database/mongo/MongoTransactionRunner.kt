package com.redevaley.database.mongo

import com.mongodb.kotlin.client.coroutine.ClientSession
import com.mongodb.kotlin.client.coroutine.MongoClient

class MongoTransactionRunner(
    private val client: MongoClient,
) {
    suspend fun <T> execute(block: suspend (ClientSession) -> T): T {
        val session = client.startSession()
        try {
            session.startTransaction()
            return block(session).also { session.commitTransaction() }
        } catch (error: Throwable) {
            runCatching { session.abortTransaction() }
            throw error
        } finally {
            session.close()
        }
    }
}
