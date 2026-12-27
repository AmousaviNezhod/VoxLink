// aliyun serves the google-services implementation jar but 502s every
// plugin-marker jar; map the plugin id straight to the implementation
// coordinates so the marker is never fetched.
pluginManagement {
  resolutionStrategy {
    eachPlugin {
      if (requested.id.id == "com.google.gms.google-services") {
        useModule("com.google.gms:google-services:${requested.version}")
      }
    }
  }
  repositories {
    // dl.google.com is unreachable from some networks; aliyun mirrors the
    // same google maven artifacts and keeps CLI builds working offline.
    // NOTE: com.google.devtools.ksp lives on mavenCentral/plugin portal, not
    // here — excluded so its lookups skip this mirror.
    maven("https://maven.aliyun.com/repository/google") {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google\\.gms.*")
        includeGroupByRegex("com\\.google\\.oboe.*")
        includeGroupByRegex("com\\.google\\.android.*")
        includeGroupByRegex("com\\.google\\.firebase.*")
        includeGroup("com.google.testing.platform")
        includeGroupByRegex("androidx.*")
      }
    }
    mavenCentral()
    gradlePluginPortal()
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
  }
}

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    maven("https://maven.aliyun.com/repository/google") {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google\\.gms.*")
        includeGroupByRegex("com\\.google\\.oboe.*")
        includeGroupByRegex("com\\.google\\.android.*")
        includeGroupByRegex("com\\.google\\.firebase.*")
        includeGroup("com.google.testing.platform")
        includeGroupByRegex("androidx.*")
      }
    }
    google()
    mavenCentral()
  }
}

rootProject.name = "VoxLink"

include(":app")
