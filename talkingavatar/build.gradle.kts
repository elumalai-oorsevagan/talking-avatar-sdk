plugins {
    alias(libs.plugins.android.library)
}

description = "talkingavatar: umbrella artifact (core, UI, audio, Filament renderer) for one-line integration"

android {
    namespace = "io.github.elumalaioorsevagan.talkingavatar.all"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig { minSdk = libs.versions.minSdk.get().toInt() }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":avatar-core"))
    api(project(":avatar-ui"))
    api(project(":avatar-audio"))
    api(project(":avatar-renderer-filament"))
}
