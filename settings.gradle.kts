// Dec 11 2026: Maven Central rate-limits GitHub's build machines (HTTP 429). Google's official mirror of Maven Central
// is tried first; Maven Central stays as the fallback. Same artifacts, same checksums.
pluginManagement { repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral()
    // Owner-approved 2026-11-27: WebRTC voice detector (android-vad, MIT). JitPack is used for that one library only.
    maven("https://jitpack.io") { content { includeGroup("com.github.gkonovalov.android-vad") } } } }
rootProject.name = "Ignacio AI agent"
include(":app")
