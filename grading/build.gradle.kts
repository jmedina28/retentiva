/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest

/*
 * Whether an answer is right, and why. It runs on the JVM and in JavaScript, and gives the same on both. Its JavaScript
 * library has what all of them export.
 */
plugins {
    kotlin("multiplatform")
}

kotlin {
    jvmToolchain(21)
    jvm {
        compilerOptions {
            // It can be used from Java 11 on, and what that version lacks does not compile.
            jvmTarget = JvmTarget.JVM_11
            freeCompilerArgs.add("-Xjdk-release=11")
        }
    }
    js {
        // It has all the modules, so an app loads those of Kotlin once.
        outputModuleName = "retentiva"
        // Files made to take forever are big, and the usual two seconds are not enough on a busy computer.
        nodejs { testTask { useMocha { timeout = "60s" } } }
        useEsModules()
        binaries.library()
        generateTypeScriptDefinitions()
        compilerOptions { target = "es2015" }
    }

    sourceSets {
        all {
            languageSettings.optIn("retentiva.course.CourseInternal")
            languageSettings.optIn("retentiva.textmap.EngineInternal")
        }
        commonMain.dependencies {
            api(project(":course"))
            api(project(":progress"))
            // To know which answers of the history count, when they are graded again.
            api(project(":memory"))
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        jsMain {
            languageSettings.optIn("kotlin.js.ExperimentalJsExport")
            languageSettings.optIn("kotlin.js.ExperimentalJsStatic")
        }
    }
}

// The same cases, stored as data, for both platforms.
val root = rootDir.path
val filesOfTheTests = files("src/commonTest", "$root/docs", "$root/README.md", "$root/examples")
tasks.withType<Test>().configureEach {
    inputs.files(filesOfTheTests)
    systemProperty("root", root)
}
tasks.withType<KotlinJsTest>().configureEach {
    inputs.files(filesOfTheTests)
    environment("ROOT", root)
}

// The library as a JavaScript program sees it, once it is built. It has all the modules, so the tests of the others run
// with it too.
val testFromJavaScript = tasks.register<Exec>("testFromJavaScript") {
    group = "verification"
    description = "Uses the built JavaScript library from JavaScript."
    dependsOn("jsNodeProductionLibraryDistribution")
    val tests = files(listOf("grading", "memory", "course").map { "$root/$it/src/jsTest/javascript/library.test.mjs" })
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
