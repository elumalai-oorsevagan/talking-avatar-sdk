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
        google()
        mavenCentral()
    }
}

rootProject.name = "TalkingAvatarSDK"

include(":avatar-core")
include(":avatar-ui")
include(":avatar-audio")
include(":avatar-renderer-filament")
include(":sample-app")
include(":talkingavatar")
include(":talkingavatar-bom")
