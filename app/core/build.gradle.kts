plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()

    // OnlyWriterTest reads the main sources of both modules, so a change there must rerun the tests.
    systemProperty("dipstick.projectDir", projectDir.absolutePath)
    inputs.files(fileTree("src/main"), fileTree("../android/src/main"))
        .withPropertyName("scannedSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)

    // EmulatorProbeTest reads this. A run against an emulator depends on more than these inputs, so
    // its result is never reused.
    val emulator = providers.environmentVariable("DIPSTICK_EMULATOR").orElse("")
    inputs.property("dipstickEmulator", emulator)
    outputs.upToDateWhen { emulator.get().isEmpty() }
    outputs.doNotCacheIf("it runs against an emulator") { emulator.get().isNotEmpty() }
}
