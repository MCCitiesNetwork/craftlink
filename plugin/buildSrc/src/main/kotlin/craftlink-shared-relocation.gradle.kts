plugins {
    id("com.gradleup.shadow")
}

// Every package the plugin shades is relocated here and nowhere else, so another plugin shipping
// a different version cannot clash.
val prefix = "com.minecraftcitiesnetwork.craftlink.libraries"

tasks.named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
    listOf(
        "org.spongepowered",
        "io.leangen.geantyref",
        "org.yaml",
        "com.minecraftcitiesnetwork.pluginInfrastructure",
    ).forEach {
        relocate(it, "$prefix.$it")
    }
}
