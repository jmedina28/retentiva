/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest

/*
 * The learner's history: what happened, and how it is read and written. It runs on the JVM and in JavaScript, so
 * nothing here opens a file, looks at the clock or makes up an identifier. Whoever uses it passes the texts already
 * read.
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
            languageSettings.optIn("kotlinx.serialization.ExperimentalSerializationApi")
            languageSettings.optIn("retentiva.textmap.EngineInternal")
        }
        commonMain.dependencies {
            // Its types are part of the events: what the learner answered is a `JsonElement`.
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
            // Its tables by text are in what it gives to the other modules of the engine.
            api(project(":textmap"))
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
val filesOfTheTests = files("src/commonTest/cases", "$root/docs/progress-format.md", "$root/README.md")
tasks.withType<Test>().configureEach {
    inputs.files(filesOfTheTests)
    systemProperty("root", root)
}
tasks.withType<KotlinJsTest>().configureEach {
    inputs.files(filesOfTheTests)
    environment("ROOT", root)
}
