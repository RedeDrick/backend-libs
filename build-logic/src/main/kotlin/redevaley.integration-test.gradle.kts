// Integration tests against real dependencies (MongoDB, Redis) via Testcontainers.
// Sources live in src/integrationTest/kotlin and run as part of `check`, after unit tests.
// They need a Docker daemon; CI runners (ubuntu-24.04) provide one.
plugins {
    id("redevaley.kotlin-library")
    `jvm-test-suite`
    id("org.jetbrains.kotlinx.kover")
}

val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")

testing {
    suites {
        val test = getByName<JvmTestSuite>("test")
        register<JvmTestSuite>("integrationTest") {
            useKotlinTest(catalog.findVersion("kotlin").get().requiredVersion)
            dependencies {
                implementation(project())
                implementation(catalog.findLibrary("testcontainers-core").get())
                implementation(catalog.findLibrary("kotlinx-coroutines-core").get())
            }
            targets.configureEach {
                testTask.configure {
                    shouldRunAfter(test)
                    // Images are pinned by digest in the tests; never reuse containers between runs.
                    systemProperty("testcontainers.reuse.enable", "false")
                    maxParallelForks = 1
                }
            }
        }
    }
}

tasks.named("check") { dependsOn(testing.suites.named("integrationTest")) }

// Integration tests count towards coverage, but their own classes are not production code.
kover {
    currentProject {
        sources {
            excludedSourceSets.add("integrationTest")
        }
    }
}
