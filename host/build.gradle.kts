// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

plugins {
    kotlin("multiplatform")
}

// Runs a BBC Micro on the host without a window: the emulation thread, sound,
// typing, media and state files, options, headless runs and debugging from an
// editor. A front end such as :desktop adds the window. No AWT or Swing here.
kotlin {
    jvm()

    sourceSets {
        commonMain.dependencies { api(project(":bbc")) }
        jvmMain.dependencies {
            api(project(":debugger"))
            api(project(":dap"))
            implementation(project(":devkit"))
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        jvmTest.dependencies { implementation(project(":devkit")) }
    }
}

// The ROMs go in the jar, so the emulator runs from any directory (--roms DIR
// still overrides them). Only the ones the emulator uses: roms/ may hold others.
val romResources = tasks.register<Sync>("romResources") {
    from(rootProject.file("roms")) {
        include("os.rom", "basic.rom", "dnfs.rom", "bplus/*.rom", "master/*.rom")
        into("beebslop/roms")
    }
    into(layout.buildDirectory.dir("generated/romResources"))
}
kotlin.sourceSets.getByName("jvmMain").resources.srcDir(romResources)

// Files the tests read from the repository, so Gradle reruns them when one changes.
// The ROMs already count, as resources.
tasks.withType<Test>().configureEach {
    systemProperty("beebslop.romDirectory", rootProject.file("roms").absolutePath)
    inputs.files(
        listOf("tapes/welcome-english.uef", "programs/greeting.asm", "programs/hello.bas").map { rootProject.file(it) },
    ).withPropertyName("testMedia")
}
