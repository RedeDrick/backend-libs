plugins {
    id("redevaley.kotlin-library")
    `maven-publish`
}

val buildChannel = providers.gradleProperty("buildChannel").orElse("development")
val developmentBuild = buildChannel.get() == "development"
val productionCiBuild = buildChannel.get() == "production" && System.getenv("GITHUB_ACTIONS") == "true"

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
        }
    }

    repositories {
        if (buildChannel.get() == "production") {
            maven {
                name = "githubPackages"
                url = uri("https://maven.pkg.github.com/${(System.getenv("GITHUB_REPOSITORY") ?: "rededrick/backend-libs").lowercase()}")
                credentials {
                    username = System.getenv("GITHUB_ACTOR")
                    password = System.getenv("GITHUB_TOKEN")
                }
            }
        }
    }
}

tasks.register("publishDev") {
    group = "publishing"
    description = "Publishes a development-only artifact to Maven Local."
    dependsOn("publishToMavenLocal")
    enabled = developmentBuild
}

tasks.register("publishProduction") {
    group = "publishing"
    description = "Publishes the production artifact; GitHub Actions only."
    dependsOn("publishMavenPublicationToGithubPackagesRepository")
    enabled = productionCiBuild
}

tasks.named("publish") { dependsOn("publishDev") }
