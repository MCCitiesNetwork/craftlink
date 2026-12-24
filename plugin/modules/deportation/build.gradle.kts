plugins {
    id("craftlink-module")
}

dependencies {
    // Deportation is a plugin on the server, so it is never bundled.
    compileOnly(libs.deportation.api)
    testImplementation(libs.deportation.api)
}
