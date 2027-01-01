plugins {
    alias(libs.plugins.android.application) // It compiles Kotlin itself, with the version in the catalog.
    alias(libs.plugins.kotlin.compose)
}

/** Which commit this is, for the transcript header. Only CI says. */
val commit = providers.environmentVariable("DIPSTICK_COMMIT").map { it.take(7) }.orElse("local")

android {
    namespace = "io.github.sdnick484.dipstick.android"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.sdnick484.dipstick"
        minSdk = 34
        targetSdk = 37
        versionCode = 1
        versionName = "0.0.1"
        buildConfigField("String", "COMMIT", "\"${commit.get()}\"")
    }

    buildFeatures {
        buildConfig = true // For the version and the commit in the transcript header.
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
}
