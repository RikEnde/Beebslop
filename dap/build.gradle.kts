// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

plugins {
    kotlin("multiplatform")
}

// A Debug Adapter Protocol server, so editors can debug programs on any machine
// that has a DebugTarget (:debugger). It depends on nothing else. JVM-only.
kotlin {
    jvm {
        // Java 17 bytecode and API, whichever JDK runs the build, so the jar runs on 17+.
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
            freeCompilerArgs.add("-Xjdk-release=17")
        }
    }

    sourceSets {
        jvmMain.dependencies { api(project(":debugger")) }
        jvmTest.dependencies { implementation(kotlin("test")) }
    }
}
