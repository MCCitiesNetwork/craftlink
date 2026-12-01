plugins {
    `java-library`
    id("craftlink-conventions")
}

// The events other plugins listen to are Bukkit events, so api compiles against Paper.
dependencies {
    compileOnlyApi(libs.paper.api)
    testImplementation(libs.paper.api)
}
