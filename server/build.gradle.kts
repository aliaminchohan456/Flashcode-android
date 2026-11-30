plugins {
    id("opencode.android.library")
}

android {
    namespace = "ai.opencode.server"
    // Shared test support (WireFixture, the network block's guard plugin) for modules above.
    testFixtures { enable = true }
    packaging {
        jniLibs {
            keepDebugSymbols += "**/libopencode_server.so"
        }
    }
}

dependencies {
    api(project(":core"))
    api(libs.okhttp)
    // Walks SAF-granted document trees so scoped folders can be mirrored into app-private workspaces.
    implementation(libs.androidx.documentfile)
    implementation(libs.okhttp.sse)
    testImplementation(libs.okhttp.mockwebserver)
    testFixturesApi(testFixtures(project(":core")))
}
