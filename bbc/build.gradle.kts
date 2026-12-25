// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

plugins {
    kotlin("multiplatform")
}

kotlin {
    jvm()
    macosArm64()
    macosX64()
    linuxArm64()
    linuxX64()
    mingwX64()

    sourceSets {
        commonMain.dependencies { api(project(":cpu")) }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}

// ROMs, tapes and discs remain local inputs, never resources packaged into the library.
tasks.withType<Test>().configureEach {
    systemProperty("beebslop.romDirectory", rootProject.file("roms").absolutePath)
    systemProperty("beebslop.tapeDirectory", rootProject.file("tapes").absolutePath)
    systemProperty("beebslop.discDirectory", rootProject.file("discs").absolutePath)
    inputs.dir(rootProject.file("roms")).withPropertyName("bbcRoms")
    inputs.files(
        listOf("tapes/welcome-english.uef", "tapes/welcome-german.uef", "discs/welcome.ssd").map { rootProject.file(it) },
    ).withPropertyName("bbcMedia")
    testLogging { events("passed", "skipped", "failed") }
}
