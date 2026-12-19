plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "org.kohra"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.kohra.alert"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true   // required by aws-crt-android
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/shared-assets"))
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// The app reads the same thresholds, exclusion points and replay traces as the rest of the repo.
// They are copied into the APK's assets at build time, so there is one source of truth.
val copySharedAssets by tasks.registering(Copy::class) {
    val repo = rootProject.projectDir.parentFile
    from(repo.resolve("shared/config/defaults.json"))
    from(repo.resolve("data/corridors")) { include("*.geojson"); into("corridors") }
    from(repo.resolve("data/map")) { include("*.json", "*.geojson"); into("map") }
    from(repo.resolve("data/traces")) { include("**/*.csv"); into("traces") }
    into(layout.buildDirectory.dir("generated/shared-assets"))
}
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach { dependsOn(copySharedAssets) }
tasks.matching { it.name.startsWith("lint") || it.name.startsWith("generate") && it.name.endsWith("LintReportModel") }.configureEach { dependsOn(copySharedAssets) }

dependencies {
    implementation(project(":core"))

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // World map: open-source MapLibre with free satellite and street tiles (no key, no billing)
    implementation("org.maplibre.gl:android-sdk:11.13.5")

    // Turn-by-turn navigation. The 0.38.0 UI uses the plain-Android MapLibre 11.x (like the
    // map above); the 0.48 UI uses the multiplatform maplibre-compose, which needs compileSdk 37.2.
    val ferrostar = "0.38.0"
    implementation("com.stadiamaps.ferrostar:core:$ferrostar")
    implementation("com.stadiamaps.ferrostar:composeui:$ferrostar")
    implementation("com.stadiamaps.ferrostar:maplibreui:$ferrostar")
    implementation(platform("com.squareup.okhttp3:okhttp-bom:4.12.0"))   // the HTTP client Ferrostar's router calls use
    implementation("com.squareup.okhttp3:okhttp")

    // Fused location (1 Hz, high accuracy)
    implementation("com.google.android.gms:play-services-location:21.3.0")

    // MQTT over WebSocket with SigV4: the AWS IoT Device SDK for Java v2 (Android artifacts).
    // The older AWS SDK for Android reached end of support on 1 Aug 2026 and is not used.
    // Exact versions (the ones that resolved and were tested on 19 Dec 2026): a floating version could change the build under us.
    implementation("software.amazon.awssdk.iotdevicesdk:aws-iot-device-sdk:1.34.2") {
        // the SDK pulls in the desktop aws-crt jar; Android uses the aws-crt-android aar instead (same classes)
        exclude(group = "software.amazon.awssdk.crt", module = "aws-crt")
    }
    implementation("software.amazon.awssdk.crt:aws-crt-android:0.50.3")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
