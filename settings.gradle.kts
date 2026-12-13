pluginManagement {
    includeBuild("build-logic")

    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)

    repositories {
        mavenCentral()
    }
}

rootProject.name = "backend-libs"

include(
    ":libs:core",
    ":libs:contracts",
    ":libs:database",
    ":libs:redis",
    ":libs:security",
    ":libs:observability",
    ":libs:web",
    ":libs:openapi-contract",
)
