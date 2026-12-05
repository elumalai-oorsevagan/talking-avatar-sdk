// Standalone consumer project: builds an app against the *published* TalkingAvatarSDK artifacts in
// ../../build/repo (not the project modules), with R8 minification. Run via tools/consumer-check/verify.sh.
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
        maven { url = uri("../../build/repo") }
        google()
        mavenCentral()
    }
}

rootProject.name = "consumer-check"
include(":app")
