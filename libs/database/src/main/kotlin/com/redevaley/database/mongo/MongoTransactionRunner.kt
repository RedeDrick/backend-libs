package com.redevaley.database.mongo

import com.mongodb.MongoException
import com.mongodb.kotlin.client.coroutine.ClientSession
import com.mongodb.kotlin.client.coroutine.MongoClient
import kotlinx.coroutines.delay
import java.util.concurrent.ThreadLocalRandom

/**
 * Runs a block in a multi-document transaction.
 *
 * MongoDB aborts concurrent transactions that touch the same document with a
 * `TransientTransactionError` (WriteConflict) and expects the client to run the whole
 * transaction again; a commit whose outcome is unknown carries
 * `UnknownTransactionCommitResult` and is safe to commit again. Both are retried here, with
 * jittered backoff, up to [maxAttempts]. The block is re-executed from the start, so it must
 * read inside the session (as idempotent writes already do). Business exceptions thrown by the
 * block are never retried.
 */
class MongoTransactionRunner(
    private val client: MongoClient,
    private val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    private val backoffMillis: (attempt: Int) -> Long = { attempt ->
        ThreadLocalRandom.current().nextLong(1, (BASE_BACKOFF_MILLIS shl attempt.coerceAtMost(MAX_BACKOFF_SHIFT)) + 1)
    },
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be positive" }
    }

    suspend fun <T> execute(block: suspend (ClientSession) -> T): T {
        var attempt = 1
        while (true) {
            try {
                return executeOnce(block)
            } catch (error: MongoException) {
                if (!error.hasErrorLabel(MongoException.TRANSIENT_TRANSACTION_ERROR_LABEL) || attempt >= maxAttempts) throw error
                delay(backoffMillis(attempt))
                attempt++
            }
        }
    }

    private suspend fun <T> executeOnce(block: suspend (ClientSession) -> T): T {
        val session = client.startSession()
        try {
            session.startTransaction()
            val result = try {
                block(session)
            } catch (error: Throwable) {
                runCatching { session.abortTransaction() }
                throw error
            }
            commit(session)
            return result
        } finally {
            session.close()
        }
    }

    private suspend fun commit(session: ClientSession) {
        var attempt = 1
        while (true) {
            try {
                session.commitTransaction()
                return
            } catch (error: MongoException) {
                val unknown = error.hasErrorLabel(MongoException.UNKNOWN_TRANSACTION_COMMIT_RESULT_LABEL)
                if (!unknown || attempt >= maxAttempts) {
                    if (!unknown) runCatching { session.abortTransaction() }
                    throw error
                }
                attempt++
            }
        }
    }

    private companion object {
        const val DEFAULT_MAX_ATTEMPTS = 8
        const val BASE_BACKOFF_MILLIS = 5L
        const val MAX_BACKOFF_SHIFT = 6
    }
}
