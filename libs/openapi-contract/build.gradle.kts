plugins {
    id("redevaley.publishable-library")
}

// Test-only library: services add it to testImplementation/integrationTestImplementation.
// It is never on a runtime classpath, so the parser and validator do not ship in images.
dependencies {
    api(platform("io.ktor:ktor-bom:${libs.versions.ktor.get()}"))
    api(libs.ktor.server.core)
    api(libs.swagger.parser)
    api(libs.kotlinx.serialization.json)
    implementation(libs.swagger.request.validator)
    testImplementation("io.ktor:ktor-server-test-host")
    testImplementation(libs.ktor.server.netty)
    testImplementation(project(":libs:web"))
    testImplementation(kotlin("test"))
}
