package com.redevaley.database.mongo.migration

import com.mongodb.client.model.Filters
import com.mongodb.client.model.UpdateOptions
import com.mongodb.client.model.Updates
import com.mongodb.kotlin.client.coroutine.MongoDatabase
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext
import org.bson.Document
import java.util.Date
import java.util.UUID
import java.util.logging.Logger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Same words as `IndexReconciliationMode` where they mean the same: VALIDATE never writes. */
enum class MigrationMode {
    /** Fails when a migration is missing. */
    VALIDATE,

    /** Applies what is missing. The default: a migration is locked, versioned and safe to resume. */
    APPLY,

    /** Reports what APPLY would do and writes nothing. */
    DRY_RUN;

    companion object {
        fun fromEnvironment(value: String? = System.getenv("MONGO_MIGRATION_MODE")): MigrationMode {
            val name = value?.trim()?.takeIf(String::isNotEmpty)?.replace('-', '_') ?: return APPLY
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
                ?: error("MONGO_MIGRATION_MODE must be validate, apply or dry-run")
        }
    }
}

/** The defaults leave room for the game: small batches, with a pause between them. */
data class MigrationPace(
    val batchSize: Int = 500,
    val pause: Duration = 50.milliseconds,
    /** A batch must finish within the lease. */
    val lease: Duration = 60.seconds,
    val waitForOtherReplica: Duration = 10.minutes,
) {
    init {
        require(batchSize in 1..MAX_BATCH) { "batchSize must be between 1 and $MAX_BATCH" }
    }

    private companion object {
        const val MAX_BATCH = 10_000
    }
}

data class MigrationState(
    val version: String,
    val applied: Boolean,
    val remaining: Long,
    val durationMillis: Long? = null,
    val appliedAt: Date? = null,
)

class MigrationException(message: String) : IllegalStateException(message)

/**
 * Applies the [migrations] of one service in version order and records each one in `schema_migrations`.
 * The record's id is `service/version`, because services may share a database.
 */
class MongoMigrationRunner(
    private val database: MongoDatabase,
    private val service: String,
    private val build: String,
    migrations: List<MongoMigration>,
    private val pace: MigrationPace = MigrationPace(),
    private val onState: (MigrationState) -> Unit = {},
) {
    private val migrations = migrations.sortedBy(MongoMigration::version)
    private val history = database.getCollection<Document>(COLLECTION)
    private val lease = MigrationLease(database, service, UUID.randomUUID().toString(), pace.lease)

    init {
        require(service.matches(Regex("[a-z0-9-]{1,40}"))) { "service must be a short lowercase name" }
        require(migrations.map { it.version.take(ORDER_LENGTH) }.toSet().size == migrations.size) { "migration numbers must be unique" }
    }

    suspend fun run(mode: MigrationMode = MigrationMode.fromEnvironment()): List<MigrationState> {
        val pending = pending()
        when {
            pending.isEmpty() -> Unit
            mode == MigrationMode.VALIDATE ->
                throw MigrationException("$service has pending data migrations: ${pending.joinToString { it.version }}")
            mode == MigrationMode.DRY_RUN -> pending.forEach {
                logger.info("Dry run: $service/${it.version} would change ${it.remaining(database)} documents")
            }
            else -> applyPending()
        }
        return states().onEach(onState)
    }

    private suspend fun applyPending() {
        val waited = TimeSource.Monotonic.markNow()
        while (!lease.acquire()) {
            if (waited.elapsedNow() > pace.waitForOtherReplica) {
                throw MigrationException("Another replica of $service is still migrating")
            }
            delay(WAIT_STEP)
        }
        try {
            // Read again: the replica that held the lease may have applied everything.
            pending().forEach { apply(it) }
        } finally {
            withContext(NonCancellable) { runCatching { lease.release() } }
        }
    }

    private suspend fun pending(): List<MongoMigration> {
        val records = records()
        migrations.forEach { migration ->
            val stored = records[migration.version]?.getString("checksum") ?: return@forEach
            if (stored != migration.checksum) {
                throw MigrationException("$service/${migration.version} changed after it started running; write a new version")
            }
        }
        val pending = migrations.filter { records[it.version]?.getString("status") != APPLIED }
        val lastApplied = records.filterValues { it.getString("status") == APPLIED }.keys.maxOrNull()
        pending.firstOrNull { lastApplied != null && it.version < lastApplied }?.let {
            throw MigrationException("$service/${it.version} sorts before $lastApplied, which is already applied; renumber it")
        }
        return pending
    }

    private suspend fun apply(migration: MongoMigration) {
        val clock = TimeSource.Monotonic.markNow()
        val previous = records()[migration.version]
        val before = previous?.getLong("durationMs") ?: 0L
        fun elapsed() = before + clock.elapsedNow().inWholeMilliseconds

        var left = migration.remaining(database)
        // Zero with no record: the change was made before this mechanism existed, so it is only recorded.
        val alreadyDone = left == 0L && previous == null
        var cursor = previous?.get("cursor")
        var passes = 0
        while (left > 0) {
            if (++passes > MAX_PASSES) {
                record(migration, RUNNING, null, elapsed())
                throw MigrationException("$service/${migration.version} finished, but $left documents still need it")
            }
            onState(MigrationState(migration.version, applied = false, remaining = left))
            pass(migration, cursor, ::elapsed)
            // The previous version of the service may have written more; those are behind the cursor.
            cursor = null
            left = migration.remaining(database)
        }
        holdLease(migration)
        record(migration, APPLIED, null, elapsed(), alreadyDone)
        logger.info("Applied $service/${migration.version} in ${elapsed()} ms" + if (alreadyDone) " (was already done)" else "")
    }

    private suspend fun pass(migration: MongoMigration, start: Any?, elapsed: () -> Long) {
        var cursor = start
        while (true) {
            holdLease(migration)
            val step = migration.batch(MigrationBatch(database, cursor, pace.batchSize))
            cursor = step.cursor
            record(migration, RUNNING, cursor, elapsed())
            if (step.done) return
            delay(pace.pause)
        }
    }

    private suspend fun holdLease(migration: MongoMigration) {
        if (!lease.renew()) throw MigrationException("Lost the lease while running $service/${migration.version}")
    }

    private suspend fun record(migration: MongoMigration, status: String, cursor: Any?, durationMs: Long, alreadyDone: Boolean = false) {
        val updates = mutableListOf(
            Updates.set("service", service),
            Updates.set("version", migration.version),
            Updates.set("checksum", migration.checksum),
            Updates.set("appliedBy", "$service@$build"),
            Updates.set("durationMs", durationMs),
            Updates.set("status", status),
            if (cursor == null) Updates.unset("cursor") else Updates.set("cursor", cursor),
        )
        if (status == APPLIED) {
            updates += Updates.currentDate("appliedAt")
            updates += Updates.set("alreadyDone", alreadyDone)
        }
        history.updateOne(Filters.eq("_id", "$service/${migration.version}"), Updates.combine(updates), UpdateOptions().upsert(true))
    }

    private suspend fun states(): List<MigrationState> {
        val records = records()
        return migrations.map { migration ->
            val record = records[migration.version]
            val applied = record?.getString("status") == APPLIED
            MigrationState(
                version = migration.version,
                applied = applied,
                remaining = if (applied) 0 else migration.remaining(database),
                durationMillis = record?.getLong("durationMs"),
                appliedAt = record?.getDate("appliedAt"),
            )
        }
    }

    private suspend fun records(): Map<String, Document> =
        history.find(Filters.eq("service", service)).toList().associateBy { it.getString("version") }

    private companion object {
        const val COLLECTION = "schema_migrations"
        const val RUNNING = "RUNNING"
        const val APPLIED = "APPLIED"
        const val ORDER_LENGTH = 4
        const val MAX_PASSES = 3
        val WAIT_STEP = 250.milliseconds
        val logger: Logger = Logger.getLogger("com.redevaley.database.mongo.migrations")
    }
}
