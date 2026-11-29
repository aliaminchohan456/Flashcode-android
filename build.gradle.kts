// Plugins come from build-logic (convention plugins: opencode.android.library,
// opencode.android.feature, opencode.android.application).

val robolectricSdkDir = layout.buildDirectory.dir("robolectric-sdks")
val prepareRobolectricSdks = tasks.register<Sync>("prepareRobolectricSdks") {
    // Resolve each SDK separately: Gradle would select just one version in a shared configuration.
    for (sdk in listOf(libs.android.all.api34, libs.android.all.api35)) {
        from(configurations.detachedConfiguration(sdk.get()).apply { isTransitive = false })
    }
    into(robolectricSdkDir)
}

val robolectricDependencyDir = tasks.register<DefaultTask>("resolveRobolectricDependencyDir") {
    val projectPath = rootProject.projectDir.absolutePath
    val sdkPath = robolectricSdkDir.get().asFile.absolutePath
    outputs.file(layout.buildDirectory.file("robolectric-dependency-dir.txt"))
    doLast {
        val dependencyDir = if (System.getProperty("os.name").startsWith("Windows")) {
            val process = ProcessBuilder(
                "cmd.exe", "/c", "for %I in (\"$projectPath\") do @echo %~sI",
            ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText().trim()
            check(process.waitFor() == 0) { "Couldn't resolve the Windows short project path" }
            File(output.ifEmpty { projectPath }, "build/robolectric-sdks").absolutePath
        } else {
            sdkPath
        }
        outputs.files.singleFile.writeText(dependencyDir)
    }
}

subprojects {
    tasks.withType<Test>().configureEach {
        // Local runs enforce wall-clock budgets; don't reuse CI results for those runs.
        inputs.property("ci", providers.environmentVariable("CI").orElse("false"))
        if (configurations.getByName("testImplementation").dependencies.any { it.group == "org.robolectric" && it.name == "robolectric" }) {
            inputs.files(prepareRobolectricSdks).withPathSensitivity(PathSensitivity.RELATIVE)
            dependsOn(robolectricDependencyDir)
            systemProperty("robolectric.offline", "true")
            val dependencyDirFile = robolectricDependencyDir.map { it.outputs.files.singleFile }
            inputs.file(dependencyDirFile).withPropertyName("robolectricDependencyDir")
            doFirst { systemProperty("robolectric.dependency.dir", dependencyDirFile.get().readText()) }
        }
    }
}
