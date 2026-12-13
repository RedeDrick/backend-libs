plugins {
    id("redevaley.publishable-library")
    id("redevaley.integration-test")
}
dependencies {
    api(libs.mongodb.kotlin.coroutine)
    "integrationTestImplementation"(libs.testcontainers.mongodb)
}
