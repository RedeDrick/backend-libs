plugins {
    id("redevaley.publishable-library")
}
dependencies {
    api(libs.kotlinx.serialization.json)
}
publishing {
    publications.named<MavenPublication>("maven") {
        groupId = "com.redevaley.libs"
        artifactId = "contracts"
        version = project.version.toString()
    }
}
