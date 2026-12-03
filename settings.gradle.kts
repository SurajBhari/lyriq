pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // Optional local mirror (set LYRIQ_M2=/path/to/m2) for offline or rate-limited builds.
        System.getenv("LYRIQ_M2")?.let { maven("file://$it") }
        google()
        mavenCentral()
    }
}
rootProject.name = "Lyriq"
include(":app")
