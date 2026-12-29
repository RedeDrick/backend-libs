plugins {
    id("redevaley.publishable-library")
}
dependencies {
    api(platform("io.ktor:ktor-bom:${libs.versions.ktor.get()}"))
    api(libs.bundles.ktor.server)
    api(libs.kotlinx.serialization.json)
    api(project(":libs:contracts"))
    implementation(project(":libs:core"))
    implementation(project(":libs:security"))
    implementation(libs.logback.classic)
    testImplementation("io.ktor:ktor-server-test-host")
    testImplementation(kotlin("test"))
}
