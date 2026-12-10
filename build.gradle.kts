import org.gradle.jvm.tasks.Jar

val versionBase = providers.gradleProperty("versionBase").orElse("0.0.1").get()
val buildChannel = providers.gradleProperty("buildChannel").orElse("development").get()

fun gitOutput(vararg arguments: String): String? = runCatching {
    providers.exec {
        workingDir(rootDir)
        commandLine("git", *arguments)
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim().takeIf(String::isNotEmpty)
}.getOrNull()

val explicitCommit = providers.environmentVariable("GITHUB_SHA").orNull?.trim()?.takeIf(String::isNotEmpty)
val commit = (explicitCommit ?: gitOutput("rev-parse", "HEAD") ?: "local").lowercase()
val versionCommit = if (commit == "local") commit else commit.take(12)
val explicitDirty = providers.environmentVariable("SOURCE_DIRTY").orNull?.trim()?.lowercase()
val sourceDirty = when (explicitDirty) {
    "true", "1", "yes" -> true
    "false", "0", "no" -> false
    else -> gitOutput("status", "--porcelain")?.isNotEmpty() == true
}
val dirtySuffix = if (sourceDirty && buildChannel != "production") ".dirty" else ""
val artifactVersion = if (buildChannel == "production") versionBase else "$versionBase-dev.$versionCommit$dirtySuffix"

require(buildChannel in setOf("development", "production")) { "buildChannel must be development or production" }
require(commit == "local" || commit.matches(Regex("[0-9a-f]{7,40}"))) {
    "GITHUB_SHA must contain a hexadecimal Git commit"
}
if (buildChannel == "production") {
    require(System.getenv("GITHUB_ACTIONS") == "true") { "Production artifacts may only be built by GitHub Actions" }
    require(commit != "local") { "Production artifacts require GITHUB_SHA or an available Git checkout" }
    require(!sourceDirty) { "Production artifacts must be built from a clean source tree" }
    require(versionBase.matches(Regex("\\d+\\.\\d+\\.\\d+([-.][0-9A-Za-z.-]+)?")) && !versionBase.contains("SNAPSHOT")) { "versionBase must be an official release version" }
}

allprojects {
    group = "com.redevaley.libs"
    version = artifactVersion
    tasks.withType<Jar>().configureEach {
        manifest.attributes["Implementation-Version"] = artifactVersion
        manifest.attributes["Redevaley-Build-Channel"] = buildChannel
        manifest.attributes["Redevaley-Git-Commit"] = commit
        manifest.attributes["Redevaley-Build-Time"] = System.getenv("BUILD_TIME") ?: "local"
        manifest.attributes["Redevaley-Source-Dirty"] = sourceDirty.toString()
    }
}

subprojects {
    configurations.configureEach {
        resolutionStrategy.eachDependency {
            val secureVersion = when {
                requested.group == "com.fasterxml.jackson.core" &&
                    requested.name in setOf("jackson-core", "jackson-databind") -> "2.22.3"
                requested.group == "com.google.guava" && requested.name == "guava" -> "33.7.2-jre"
                requested.group == "io.netty" -> "4.2.17.Final"
                else -> null
            }
            if (secureVersion != null) {
                useVersion(secureVersion)
                because("Keep runtime dependencies on versions without known fixable HIGH/CRITICAL CVEs")
            }
        }
    }

    // A unified Docker build compiles every runtime service in one Gradle
    // invocation. Keep each service's artifact metadata tied to its own
    // gitlink instead of losing that information to the parent checkout.
    val metadataKey = name.uppercase().replace('-', '_')
    val projectCommit = providers.environmentVariable("${metadataKey}_GIT_COMMIT")
        .orNull
        ?.trim()
        ?.lowercase()
        ?.takeIf(String::isNotEmpty)
        ?: commit
    val projectDirty = when (
        providers.environmentVariable("${metadataKey}_SOURCE_DIRTY").orNull?.trim()?.lowercase()
    ) {
        "true", "1", "yes" -> true
        "false", "0", "no" -> false
        else -> sourceDirty
    }
    val projectVersionCommit = if (projectCommit == "local") projectCommit else projectCommit.take(12)
    val projectDirtySuffix = if (projectDirty && buildChannel != "production") ".dirty" else ""
    val projectArtifactVersion = if (buildChannel == "production") {
        versionBase
    } else {
        "$versionBase-dev.$projectVersionCommit$projectDirtySuffix"
    }

    require(projectCommit == "local" || projectCommit.matches(Regex("[0-9a-f]{7,40}"))) {
        "${metadataKey}_GIT_COMMIT must contain a hexadecimal Git commit"
    }

    version = projectArtifactVersion
    tasks.withType<Jar>().configureEach {
        manifest.attributes["Implementation-Version"] = projectArtifactVersion
        manifest.attributes["Redevaley-Git-Commit"] = projectCommit
        manifest.attributes["Redevaley-Source-Dirty"] = projectDirty.toString()
    }
}

tasks.register("printBuildMetadata") {
    inputs.property("artifactVersion", artifactVersion)
    inputs.property("buildChannel", buildChannel)
    inputs.property("commit", commit)
    inputs.property("sourceDirty", sourceDirty)
    doLast {
        println(
            "version=${inputs.properties["artifactVersion"]} " +
                "channel=${inputs.properties["buildChannel"]} " +
                "commit=${inputs.properties["commit"]} " +
                "dirty=${inputs.properties["sourceDirty"]}",
        )
    }
}
