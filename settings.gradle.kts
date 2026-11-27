pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral()
    // Owner-approved 2026-11-27: WebRTC voice detector (android-vad, MIT). JitPack is used for that one library only.
    maven("https://jitpack.io") { content { includeGroup("com.github.gkonovalov.android-vad") } } } }
rootProject.name = "Ignacio AI agent"
include(":app")
