// A feature module: a jar of its own in plugins/CraftLink/modules/, loaded under CraftLink's class loader.
plugins {
    `java-library`
    id("craftlink-conventions")
    id("com.gradleup.shadow")
    id("craftlink-shared-relocation")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

base {
    archivesName = "craftlink-${project.name}"
}

dependencies {
    compileOnly(project(":platform:paper-plugin"))
    compileOnly(libs.findLibrary("plugin-infrastructure").get())
    testImplementation(project(":platform:paper-plugin"))
    testImplementation(libs.findLibrary("paper-api").get())
}

tasks {
    build { dependsOn("shadowJar") }
    jar { archiveClassifier = "unshaded" }
    named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") { archiveClassifier = "" }
}

// The plugin project uses this to put the module jars in the test server's folder.
val moduleJar: Configuration by configurations.creating {
    isCanBeConsumed = true
    isCanBeResolved = false
}
artifacts { add(moduleJar.name, tasks.named("shadowJar")) }
