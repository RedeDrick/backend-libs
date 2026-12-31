package com.redevaley.database.mongo

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Updates
import com.redevaley.database.mongo.migration.MigrationException
import com.redevaley.database.mongo.migration.MigrationMode
import com.redevaley.database.mongo.migration.MigrationPace
import com.redevaley.database.mongo.migration.MigrationStep
import com.redevaley.database.mongo.migration.MongoMigration
import com.redevaley.database.mongo.migration.MongoMigrationMetrics
import com.redevaley.database.mongo.migration.MongoMigrationRunner
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.bson.Document
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class MongoMigrationIntegrationTest {
    private val pace = MigrationPace(batchSize = 10, pause = 1.milliseconds)

    private fun test(block: suspend (MongoConnection) -> Unit) = MongoTestDatabase.open().use { runBlocking(Dispatchers.IO) { block(it) } }

    private suspend fun MongoConnection.items(count: Int) =
        database.getCollection<Document>("items").insertMany((1..count).map { Document("_id", "item-%03d".format(it)).append("old", it) })

    private suspend fun MongoConnection.migrated() = database.getCollection<Document>("items").countDocuments(Filters.exists("new"))

    private suspend fun MongoConnection.record() =
        database.getCollection<Document>("schema_migrations").find(Filters.eq("_id", "users/0001_copy_old")).first()

    /** Copies `old` to `new`, counting the documents it is asked about. */
    private fun copy(definition: String = "new = old", seen: AtomicInteger = AtomicInteger(), failAt: Int = Int.MAX_VALUE) =
        MongoMigration.backfill("0001_copy_old", definition, "items", Filters.exists("new", false)) { document ->
            check(seen.incrementAndGet() != failAt) { "simulated crash" }
            Updates.set("new", document["old"])
        }

    private fun MongoConnection.runner(vararg migrations: MongoMigration) =
        MongoMigrationRunner(database, "users", "test", migrations.toList(), pace)

    @Test
    fun `two replicas starting together apply a migration once`() = test { db ->
        db.items(95)
        val seen = AtomicInteger()
        val states = coroutineScope {
            List(3) { db.runner(copy(seen = seen)) }.map { async { it.run(MigrationMode.APPLY) } }.awaitAll()
        }
        assertEquals(95, seen.get())
        assertEquals(95L, db.migrated())
        assertTrue(states.all { it.single().applied })
        assertEquals("APPLIED", db.record().getString("status"))
        assertEquals("users@test", db.record().getString("appliedBy"))
    }

    @Test
    fun `dry run writes nothing and validate refuses to start`() = test { db ->
        db.items(5)
        assertEquals(5L, db.runner(copy()).run(MigrationMode.DRY_RUN).single().remaining)
        assertFailsWith<MigrationException> { db.runner(copy()).run(MigrationMode.VALIDATE) }
        assertEquals(0L, db.migrated())
        assertEquals(listOf("items"), db.database.listCollectionNames().toList())
        db.runner(copy()).run(MigrationMode.APPLY)
        db.runner(copy()).run(MigrationMode.VALIDATE)
    }

    @Test
    fun `a migration rewritten after it was applied is refused`() = test { db ->
        db.items(5)
        db.runner(copy()).run(MigrationMode.APPLY)
        for (mode in MigrationMode.entries) {
            assertFailsWith<MigrationException>("$mode") { db.runner(copy("new = old + 1")).run(mode) }
        }
    }

    @Test
    fun `an interrupted backfill resumes where it stopped`() = test { db ->
        db.items(50)
        assertFailsWith<IllegalStateException> { db.runner(copy(failAt = 35)).run(MigrationMode.APPLY) }
        assertEquals("RUNNING", db.record().getString("status"))
        assertEquals("item-030", db.record().getString("cursor"))
        val seen = AtomicInteger()
        db.runner(copy(seen = seen)).run(MigrationMode.APPLY)
        assertEquals(16, seen.get(), "34 were done before the crash")
        assertEquals(50L, db.migrated())
        assertTrue("cursor" !in db.record())
    }

    @Test
    fun `a change made before this mechanism is recorded and not run again`() = test { db ->
        db.items(5)
        db.database.getCollection<Document>("items").updateMany(Document(), Updates.set("new", 0))
        val seen = AtomicInteger()
        db.runner(copy(seen = seen)).run(MigrationMode.APPLY)
        assertEquals(0, seen.get())
        assertEquals(true, db.record().getBoolean("alreadyDone"))
    }

    @Test
    fun `documents the previous version writes behind the cursor are migrated too`() = test { db ->
        db.items(25)
        val late = AtomicInteger()
        val migration = MongoMigration.backfill("0001_copy_old", "new = old", "items", Filters.exists("new", false)) { document ->
            if (late.getAndIncrement() == 15) runBlocking {
                db.database.getCollection<Document>("items").insertOne(Document("_id", "item-000").append("old", 0))
            }
            Updates.set("new", document["old"])
        }
        db.runner(migration).run(MigrationMode.APPLY)
        assertEquals(26L, db.migrated())
    }

    @Test
    fun `a migration that cannot finish fails instead of being recorded as applied`() = test { db ->
        db.items(3)
        val stuck = MongoMigration("0001_copy_old", "never", { 3 }, { MigrationStep(0, null, done = true) })
        assertFailsWith<MigrationException> { db.runner(stuck).run(MigrationMode.APPLY) }
        assertEquals("RUNNING", db.record().getString("status"))
    }

    @Test
    fun `a crashed holder frees the lease when it expires`() = test { db ->
        db.items(5)
        db.database.getCollection<Document>("schema_migration_locks")
            .insertOne(Document("_id", "users").append("owner", "dead").append("expiresAt", java.util.Date(System.currentTimeMillis() + 1_500)))
        assertFailsWith<MigrationException> {
            MongoMigrationRunner(db.database, "users", "test", listOf(copy()), pace.copy(waitForOtherReplica = 100.milliseconds)).run(MigrationMode.APPLY)
        }
        MongoMigrationRunner(db.database, "users", "test", listOf(copy()), pace.copy(waitForOtherReplica = 20.seconds)).run(MigrationMode.APPLY)
        assertEquals(5L, db.migrated())
    }

    @Test
    fun `versions run in order, cannot be inserted before an applied one and are separate per service`() = test { db ->
        val order = mutableListOf<String>()
        fun step(version: String): MongoMigration {
            var left = 1L
            return MongoMigration(version, version, { left }, { order += version; left = 0; MigrationStep(1, null, true) })
        }
        db.runner(step("0003_c"), step("0001_a")).run(MigrationMode.APPLY)
        assertEquals(listOf("0001_a", "0003_c"), order)
        assertFailsWith<MigrationException> { db.runner(step("0001_a"), step("0002_b"), step("0003_c")).run(MigrationMode.APPLY) }
        assertFailsWith<IllegalArgumentException> { db.runner(step("0001_a"), step("0001_b")) }
        MongoMigrationRunner(db.database, "clans", "test", listOf(step("0001_a")), pace).run(MigrationMode.APPLY)
        assertEquals(3, order.size)
    }

    @Test
    fun `metrics tell what is pending and what is done`() = test { db ->
        db.items(5)
        val registry = SimpleMeterRegistry()
        val runner = MongoMigrationRunner(db.database, "users", "test", listOf(copy()), pace, MongoMigrationMetrics(registry, "users"))
        fun gauge(name: String) = registry.get(name).gauge().value()
        runner.run(MigrationMode.DRY_RUN)
        assertEquals(1.0, gauge("valey_mongo_migrations_pending"))
        assertEquals(5.0, gauge("valey_mongo_migration_remaining_documents"))
        runner.run(MigrationMode.APPLY)
        assertEquals(0.0, gauge("valey_mongo_migrations_pending"))
        assertEquals(0.0, gauge("valey_mongo_migration_remaining_documents"))
        assertTrue(gauge("valey_mongo_migration_applied_timestamp_seconds") > 0)
    }

    @Test
    fun `the mode comes from the environment and a typo is refused`() {
        assertEquals(MigrationMode.APPLY, MigrationMode.fromEnvironment(null))
        assertEquals(MigrationMode.DRY_RUN, MigrationMode.fromEnvironment("dry-run"))
        assertFailsWith<IllegalStateException> { MigrationMode.fromEnvironment("aply") }
    }
}
