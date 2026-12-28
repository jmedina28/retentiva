/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

/*
 * The library that a JavaScript program loads: what every module exports, in one file.
 */
plugins {
    kotlin("multiplatform")
}

kotlin {
    js {
        // It has all the modules, so an app loads those of Kotlin once.
        outputModuleName = "retentiva"
        // It has no tests in Kotlin, and would run those that an old build left in the folder of its name.
        nodejs { testTask { enabled = false } }
        useEsModules()
        binaries.library()
        generateTypeScriptDefinitions()
        compilerOptions { target = "es2015" }
    }
    sourceSets { jsMain.dependencies { api(project(":forecast")) } }
}

val root = rootDir.path
val filesOfTheTests = files("$root/docs", "$root/README.md", "$root/examples")

// The library as a JavaScript program sees it, once it is built. It has all the modules, so the tests of the others run
// with it too.
val testFromJavaScript = tasks.register<Exec>("testFromJavaScript") {
    group = "verification"
    description = "Uses the built JavaScript library from JavaScript."
    dependsOn("jsNodeProductionLibraryDistribution")
    val tests = files(listOf("forecast", "session", "grading", "memory", "course")
        .map { "$root/$it/src/jsTest/javascript/library.test.mjs" })
    val library = layout.buildDirectory.dir("dist/js/productionLibrary")
    val done = layout.buildDirectory.file("reports/testFromJavaScript.txt")
    inputs.files(tests, filesOfTheTests)
    inputs.dir(library)
    outputs.file(done)
    environment("ROOT", root)
    environment("LIBRARY", library.get().file("retentiva.mjs").asFile.toURI().toString().replace("file:/", "file:///"))
    commandLine(listOf("node", "--test", "--test-reporter=tap") + tests.map { it.path })
    doFirst { standardOutput = done.get().asFile.apply { parentFile.mkdirs() }.outputStream() }
}
tasks.named("check") { dependsOn(testFromJavaScript) }
