package com.redevaley.database.mongo

import org.testcontainers.mongodb.MongoDBContainer
import java.util.UUID

/**
 * One single-node replica set (transactions need it) shared by the whole
 * integration suite; every test gets its own database so tests never collide.
 */
object MongoTestDatabase {
    // mongo:8.0.40, pinned by digest so the suite is reproducible.
    private const val IMAGE = "mongo@sha256:a41c17abd625b1417858c7c316906cf295f219a8d2fa19340b96be04b3233908"

    private val container: MongoDBContainer by lazy {
        MongoDBContainer(org.testcontainers.utility.DockerImageName.parse(IMAGE).asCompatibleSubstituteFor("mongo"))
            .withReplicaSet()
            .also(MongoDBContainer::start)
    }

    val uri: String get() = container.connectionString + "/?directConnection=true"

    fun open(): MongoConnection = MongoConnection.open(MongoConfig(uri, "it_" + UUID.randomUUID().toString().replace("-", "")))
}
