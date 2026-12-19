plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // Android ships org.json; the JVM does not, so the tests bring it. It is compileOnly for
    // the Android build (the platform provides it at runtime).
    compileOnly("org.json:json:20240303")
    testImplementation("org.json:json:20240303")
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    // Tests read the shared contracts (schemas, fixtures, defaults) from the repo root.
    systemProperty("kohra.shared", rootProject.projectDir.parentFile.resolve("shared").absolutePath)
    systemProperty("kohra.data", rootProject.projectDir.parentFile.resolve("data").absolutePath)
    systemProperty("kohra.app", rootProject.projectDir.resolve("app/src/main").absolutePath)   // read-only, for the source-structure tests
    testLogging { events("passed", "failed", "skipped"); showStandardStreams = false }
}
