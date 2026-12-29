plugins {
    alias(libs.plugins.android)
    alias(libs.plugins.kotlin) apply false // sets the version of the Kotlin that AGP runs
    alias(libs.plugins.compose)
}

android {
    namespace = "dev.netrunners.visionone"
    compileSdk {
        version = release(36) { minorApiLevel = 1 }
    }
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "dev.netrunners.visionone"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "2.0.0-dev"
        ndk { abiFilters += "arm64-v8a" }
    }
    externalNativeBuild {
        ndkBuild { path = file("src/main/cpp/Android.mk") }
    }
    buildTypes {
        debug {
            // For the emulator. The AI models only run on arm64.
            ndk { abiFilters += "x86_64" }
        }
    }
    buildFeatures {
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.tooling.preview)
    debugImplementation(libs.compose.tooling)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.compose)
    implementation(libs.lifecycle.service)
    implementation(libs.datastore)
    implementation(libs.coroutines)
    implementation(libs.qvac)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
