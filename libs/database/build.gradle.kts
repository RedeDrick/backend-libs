plugins {
    id("redevaley.publishable-library")
    id("redevaley.integration-test")
}
dependencies {
    api(libs.mongodb.kotlin.coroutine)
    // Only for services that report migration metrics; libs:observability brings it.
    compileOnly(libs.micrometer.prometheus)
    "integrationTestImplementation"(libs.micrometer.prometheus)
    "integrationTestImplementation"(libs.testcontainers.mongodb)
}
