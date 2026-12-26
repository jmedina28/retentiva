/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

/*
 * The program that checks a course before it is used or published. It does open files, and leaves everything else to
 * `course`.
 */
plugins {
    kotlin("jvm")
    application
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":course"))
    testImplementation(kotlin("test"))
}

application {
    applicationName = "validate"
    mainClass = "retentiva.validator.MainKt"
}

tasks.test {
    inputs.files("$rootDir/examples", "$rootDir/course/src/commonTest/cases")
    systemProperty("root", rootDir.path)
}
