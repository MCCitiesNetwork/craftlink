plugins {
    `java-library`
    id("craftlink-conventions")
}

// core holds the forum client and the rules. It depends on neither Paper nor api, so it
// tests without a server. Gson is compileOnly because Paper ships it at runtime.
dependencies {
    compileOnly(libs.gson)
    testImplementation(libs.gson)
}

sourceSets {
    test {
        // The API contract samples, on the test classpath as /v1/<name>.
        resources.srcDir(rootProject.file("../contract"))
    }
}
