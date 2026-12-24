plugins {
    `java-library`
    id("craftlink-conventions")
    id("com.gradleup.shadow")
    id("craftlink-shared-relocation")
    alias(libs.plugins.run.paper)
}

// The distributable is craftlink-paper-<version>.jar.
base {
    archivesName = "craftlink-paper"
}

// The feature modules' jars, for the test server.
val moduleJars: Configuration = configurations.create("moduleJars") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    moduleJars(project(":modules:libertybans", configuration = "moduleJar"))
    moduleJars(project(":modules:deportation", configuration = "moduleJar"))
    moduleJars(project(":modules:nuvotifier", configuration = "moduleJar"))
    api(projects.api)
    api(projects.core)
    compileOnlyApi(libs.paper.api)
    // LuckPerms is a required plugin on the server, so it is never bundled.
    compileOnly(libs.luckperms.api)
    implementation(libs.configurate.yaml)
    implementation(libs.plugin.infrastructure)
    // The tests compile against Adventure and Bukkit types, so Paper is on the test classpath too.
    testImplementation(libs.paper.api)
    testImplementation(libs.luckperms.api)
}

tasks {
    build {
        dependsOn(shadowJar)
    }

    jar {
        archiveClassifier = "unshaded"
    }

    shadowJar {
        archiveClassifier = ""
        // Relocations live in craftlink-shared-relocation.
        mergeServiceFiles()
    }

    processResources {
        val projectVersion = version
        inputs.property("version", projectVersion)
        filesMatching("paper-plugin.yml") {
            expand("version" to projectVersion)
        }
    }

    // Replaces the jars in the test server's modules folder, and keeps everything else there.
    val installModules = register<Sync>("installModules") {
        from(moduleJars)
        into(layout.projectDirectory.dir("run/plugins/CraftLink/modules"))
        preserve {
            include("**")
            exclude("*.jar")
        }
    }

    runServer {
        dependsOn(installModules)
        minecraftVersion(libs.versions.minecraft.get())
    }
}
