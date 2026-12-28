/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest

/*
 * The course: reading it, writing it and saying what is wrong with it. It runs on the JVM and in JavaScript, so nothing
 * here opens a file or looks at the clock. Whoever uses it passes the texts already read.
 */
plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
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
        // Files made to take forever are big, and the usual two seconds are not enough on a busy computer.
        nodejs { testTask { useMocha { timeout = "180s" } } }
        useEsModules()
        binaries.library()
        generateTypeScriptDefinitions()
        compilerOptions { target = "es2015" }
    }

    sourceSets {
        all {
            languageSettings.optIn("kotlinx.serialization.ExperimentalSerializationApi")
            languageSettings.optIn("retentiva.course.CourseInternal")
            languageSettings.optIn("retentiva.textmap.EngineInternal")
        }
        commonMain.dependencies {
            // Its types are part of the course: the data that only an app understands is a `JsonElement`.
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
            implementation(project(":textmap"))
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
val filesOfTheTests = files(
    "src/commonTest/cases", "$root/examples", "$root/docs", "$root/README.md", "$root/CONTRIBUTING.md", "$root/LICENSE",
)
tasks.withType<Test>().configureEach {
    inputs.files(filesOfTheTests)
    systemProperty("root", root)
}
tasks.withType<KotlinJsTest>().configureEach {
    inputs.files(filesOfTheTests)
    environment("ROOT", root)
}

// The library as a JavaScript program sees it, once it is built.
val testFromJavaScript = tasks.register<Exec>("testFromJavaScript") {
    group = "verification"
    description = "Uses the built JavaScript library from JavaScript."
    dependsOn("jsNodeProductionLibraryDistribution")
    val tests = file("src/jsTest/javascript/library.test.mjs")
    val library = layout.buildDirectory.dir("dist/js/productionLibrary")
    val done = layout.buildDirectory.file("reports/testFromJavaScript.txt")
    inputs.files(tests, filesOfTheTests)
    inputs.dir(library)
    outputs.file(done)
    environment("ROOT", root)
    commandLine("node", "--test", "--test-reporter=tap", tests.path)
    doFirst { standardOutput = done.get().asFile.apply { parentFile.mkdirs() }.outputStream() }
}
tasks.named("check") { dependsOn(testFromJavaScript) }
