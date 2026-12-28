/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest

/*
 * Invented learners who study with the real engine, to see whether a rule is good before giving it to anybody. It runs
 * on the JVM and in JavaScript, and gives the same numbers on both. Apps do not need it, and the JavaScript library
 * does not have it.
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
        val main = compilations["main"]
        tasks.register<JavaExec>("simulate") {
            description = "Compares two ways of studying with invented learners. Program.kt says how it is used."
            classpath(main.output.allOutputs, main.runtimeDependencyFiles)
            mainClass = "retentiva.simulator.ProgramKt"
        }
    }
    js {
        // Months of study take a while, and the usual two seconds are not enough on a busy computer.
        nodejs { testTask { useMocha { timeout = "180s" } } }
        useEsModules()
        compilerOptions { target = "es2015" }
    }

    sourceSets {
        all { languageSettings.optIn("retentiva.textmap.EngineInternal") }
        commonMain.dependencies {
            api(project(":course"))
            api(project(":progress"))
            api(project(":memory"))
            api(project(":plan"))
        }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}

// The same cases, stored as data, for both platforms.
val root = rootDir.path
val filesOfTheTests = files("src/commonTest")
tasks.withType<Test>().configureEach {
    inputs.files(filesOfTheTests)
    systemProperty("root", root)
}
tasks.withType<KotlinJsTest>().configureEach {
    inputs.files(filesOfTheTests)
    environment("ROOT", root)
}
