plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
    gradlePluginPortal()
}

dependencies {
    // Puts Shadow on every build script's classpath, so craftlink-shared-relocation can configure
    // shadowJar. Projects therefore apply com.gradleup.shadow without a version: Gradle rejects a
    // versioned request for a plugin that is already on the classpath.
    implementation(libs.shadow.gradle.plugin)
}
