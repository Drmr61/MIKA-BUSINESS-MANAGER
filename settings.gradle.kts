pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
    mavenCentral()
    gradlePluginPortal()
  }
}


dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    // Robolectric artifacts can trigger Maven Central HTTP 429 responses in CI.
    // Prefer Google's periodically synchronized Maven Central mirror for this group.
    maven("https://maven-central.storage-download.googleapis.com/maven2/") {
      name = "MavenCentralGoogleMirror"
      content {
        includeGroup("org.robolectric")
      }
    }
    google()
    mavenCentral()
  }
}

rootProject.name = "BusinessManagerPro"

include(":app")
