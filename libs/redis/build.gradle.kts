plugins {
    id("redevaley.publishable-library")
    id("redevaley.integration-test")
}
dependencies {
    api(libs.lettuce.core)
    implementation(libs.kotlinx.coroutines.core)
}
