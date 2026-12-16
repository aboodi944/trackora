pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
    // Match Robolectric’s Google-hosted Maven Central mirror when Central is unavailable.
    maven("https://maven-central.storage-download.googleapis.com/maven2")
    mavenCentral()
    gradlePluginPortal()
  }
}

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    // Match Robolectric’s Google-hosted Maven Central mirror when Central is unavailable.
    maven("https://maven-central.storage-download.googleapis.com/maven2")
    mavenCentral()
  }
}

rootProject.name = "Trackora 2.0 Native"

include(":app")
