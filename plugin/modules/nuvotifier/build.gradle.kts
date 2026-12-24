plugins {
    id("craftlink-module")
}

repositories {
    // No Maven repository has NuVotifier 2.7.3, so this takes the jar of its GitHub release. Nothing else comes from here.
    exclusiveContent {
        forRepository {
            ivy {
                name = "nuvotifier-releases"
                url = uri("https://github.com/NuVotifier/NuVotifier/releases/download")
                patternLayout { artifact("v[revision]/[module].[ext]") }
                metadataSources { artifact() }
            }
        }
        filter { includeGroup("com.vexsoftware") }
    }
}

dependencies {
    // NuVotifier is a plugin on the server, so it is never bundled.
    compileOnly(libs.nuvotifier)
    testImplementation(libs.nuvotifier)
    testImplementation(libs.plugin.infrastructure)
}
