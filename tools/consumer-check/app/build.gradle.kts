plugins {
    id("com.android.application")
}

val sdkVersion = providers.gradleProperty("sdkVersion").getOrElse("0.1.0-SNAPSHOT")

android {
    namespace = "com.example.consumer"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.consumer"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true   // R8 with only the SDK's consumer rules (no app keep rules for the SDK)
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug") // local verification only
        }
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
    // How a host integrates: the BOM aligns versions, the umbrella brings core + UI + audio + renderer.
    implementation(platform("io.github.elumalai-oorsevagan:talkingavatar-bom:$sdkVersion"))
    implementation("io.github.elumalai-oorsevagan:talkingavatar")
}
