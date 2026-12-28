/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest

/*
 * What to expect of the days to come, whether what the engine expected was what happened, and what resists the learner
 * most. It runs on the JVM and in JavaScript, and gives the same numbers on both.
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
        // Files made to take forever are big, and the usual two seconds are not enough on a busy computer.
        nodejs { testTask { useMocha { timeout = "180s" } } }
        useEsModules()
        compilerOptions { target = "es2015" }
    }

    sourceSets {
        all {
            languageSettings.optIn("retentiva.course.CourseInternal")
            languageSettings.optIn("retentiva.textmap.EngineInternal")
        }
        commonMain.dependencies { api(project(":plan")) }
        commonTest.dependencies { implementation(kotlin("test")) }
        jsMain {
            languageSettings.optIn("kotlin.js.ExperimentalJsExport")
            languageSettings.optIn("kotlin.js.ExperimentalJsStatic")
            // An app opens the forecast from the same desk as the sessions.
            dependencies { api(project(":session")) }
        }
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
