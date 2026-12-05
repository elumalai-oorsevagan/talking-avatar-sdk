plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "io.github.elumalaioorsevagan.talkingavatar.sample"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "io.github.elumalaioorsevagan.talkingavatar.sample"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.compileSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // ./gradlew :sample-app:installDebug -PdebugBackground=true → magenta renderer background
        buildConfigField("boolean", "DEBUG_BACKGROUND", (project.findProperty("debugBackground") ?: "false").toString())
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":avatar-ui"))
    implementation(project(":avatar-audio"))
    implementation(project(":avatar-renderer-filament"))
    implementation(libs.androidx.activity)
    implementation(libs.androidx.core.ktx)

    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.junit)
}
