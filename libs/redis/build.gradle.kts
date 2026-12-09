plugins {
    id("redevaley.publishable-library")
}
dependencies {
    api(libs.lettuce.core)
    implementation(libs.kotlinx.coroutines.core)
}
