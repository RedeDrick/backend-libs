plugins {
    id("redevaley.publishable-library")
}
dependencies {
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.jjwt.api)
    implementation(libs.bcrypt)
    runtimeOnly(libs.jjwt.impl)
    runtimeOnly(libs.jjwt.jackson)
    testImplementation(kotlin("test"))
}
