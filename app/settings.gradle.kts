import java.util.Properties

pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "dipstick"

include(":core")

/** The same places the Android Gradle plugin looks in. */
fun hasAndroidSdk(): Boolean {
    val inEnvironment = listOf("ANDROID_HOME", "ANDROID_SDK_ROOT")
        .any { !providers.environmentVariable(it).orNull.isNullOrBlank() }
    if (inEnvironment) return true
    val localProperties = rootDir.resolve("local.properties")
    if (!localProperties.isFile) return false
    val sdkDir = Properties().apply { localProperties.inputStream().use(::load) }.getProperty("sdk.dir")
    return !sdkDir.isNullOrBlank()
}

if (hasAndroidSdk()) {
    include(":android")
} else {
    println("Skipping the :android module: no Android SDK was found.")
}
