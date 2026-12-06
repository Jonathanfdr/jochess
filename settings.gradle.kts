pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "jochess"
include(
    ":app",
    ":core",
    ":chess-engine",
    ":chessboard",
    ":library",
    ":exercises",
    ":training",
    ":spaced-repetition",
    ":analytics",
    ":personal-coach",
    ":game-analysis",
    ":content-importer",
    ":persistence",
    ":backup-sync",
    ":tools:content-pipeline",
)
