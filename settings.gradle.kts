pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
    // Kotlin Gradle plugin marker artifacts are published to Maven Central.
    // Use Google's Maven Central mirror before the public endpoints to reduce
    // transient plugin-resolution failures in GitHub Actions.
    maven("https://maven-central.storage-download.googleapis.com/maven2/") {
      name = "MavenCentralGoogleMirrorForKotlin"
      content {
        includeGroupByRegex("org\\.jetbrains\\.kotlin.*")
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
