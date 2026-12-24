plugins {
    id("craftlink-module")
}

// LibertyBans, with the Omnibus classes in its API, is on the server when this module has work to do, so it is never bundled.
dependencies {
    compileOnly(libs.libertybans.api)
    testImplementation(libs.libertybans.api)
}
