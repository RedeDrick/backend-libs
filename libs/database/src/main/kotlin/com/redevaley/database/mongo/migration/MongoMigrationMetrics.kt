package com.redevaley.database.mongo.migration

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import java.util.concurrent.ConcurrentHashMap

/** Pass it as `onState` of the runner. Needs Micrometer, which `libs:observability` brings. */
class MongoMigrationMetrics(private val registry: MeterRegistry, private val service: String) : (MigrationState) -> Unit {
    private val states = ConcurrentHashMap<String, MigrationState>()

    init {
        Gauge.builder("valey_mongo_migrations_pending", states) { all -> all.values.count { !it.applied }.toDouble() }
            .description("Data migrations not applied yet").tag("service", service).register(registry)
    }

    override fun invoke(state: MigrationState) {
        val isNew = states.put(state.version, state) == null
        if (!isNew) return
        gauge("valey_mongo_migration_remaining_documents", "Documents a migration still has to change", state.version) { it.remaining.toDouble() }
        gauge("valey_mongo_migration_duration_seconds", "Time a migration took", state.version) { (it.durationMillis ?: 0) / MILLIS }
        gauge("valey_mongo_migration_applied_timestamp_seconds", "When a migration was applied", state.version) {
            (it.appliedAt?.time ?: 0) / MILLIS
        }
    }

    private fun gauge(name: String, description: String, version: String, value: (MigrationState) -> Double) {
        Gauge.builder(name, states) { all -> all[version]?.let(value) ?: 0.0 }
            .description(description).tag("service", service).tag("version", version).register(registry)
    }

    private companion object {
        const val MILLIS = 1_000.0
    }
}
