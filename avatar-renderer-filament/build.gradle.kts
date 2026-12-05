plugins {
    alias(libs.plugins.android.library)
}

description = "avatar-renderer-filament: on-device Filament/gltfio renderer"

android {
    namespace = "io.github.elumalaioorsevagan.talkingavatar.renderer.filament"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

}

kotlin {
    explicitApi()
    jvmToolchain(17)
}

dependencies {
    api(project(":avatar-core"))
    implementation(libs.filament.android)
    implementation(libs.filament.gltfio)
    implementation(libs.androidx.annotation)

    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
