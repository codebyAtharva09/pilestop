pluginManagement {
    repositories {
        google()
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

rootProject.name = "kohra-alert-android"

// `core` is plain Kotlin/JVM (stop detector, message builders, clock sync, UI rules, replay):
// its tests run anywhere with a JDK.
include(":core")

// `app` needs the Android SDK. Include it only when one is configured, so `./gradlew :core:test`
// also works on a machine without the SDK (CI, a laptop without Android Studio).
val sdkDir: String? = System.getenv("ANDROID_HOME")
    ?: System.getenv("ANDROID_SDK_ROOT")
    ?: file("local.properties").takeIf { it.exists() }?.readLines()
        ?.firstOrNull { it.startsWith("sdk.dir=") }?.substringAfter("=")
if (sdkDir != null) {
    include(":app")
} else {
    logger.lifecycle("No Android SDK found: building :core only. Set ANDROID_HOME or sdk.dir to build :app.")
}
