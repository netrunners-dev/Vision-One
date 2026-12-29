pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
        // The QVAC SDK, downloaded and checked by tools/fetch-qvac.sh.
        exclusiveContent {
            forRepository { maven(uri(".maven/qvac-0.28.0")) }
            filter { includeGroup("io.tether") }
        }
        // The small Holepunch libraries that QVAC uses are only published here.
        exclusiveContent {
            forRepository { maven("https://jitpack.io") }
            filter { includeGroupByRegex("com\\.github\\.holepunchto\\..*") }
        }
    }
}
rootProject.name = "vision-one"
