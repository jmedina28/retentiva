/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

/*
 * The table by text that the other modules share, so that the names of a file cannot slow them down. It is a module of
 * its own because `course` and `progress` have nothing else in common. It exports nothing to JavaScript.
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
        nodejs()
        useEsModules()
        compilerOptions { target = "es2015" }
    }

    sourceSets {
        all { languageSettings.optIn("retentiva.textmap.EngineInternal") }
    }
}
