// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

val desktopJavaVersion = 25
val composeVersion = libs.versions.compose.get()
val hostTarget = run {
    val os = System.getProperty("os.name").lowercase()
    val system = if (os.startsWith("windows")) "windows" else if (os.startsWith("mac")) "macos" else "linux"
    "$system-" + if (System.getProperty("os.arch") in setOf("aarch64", "arm64")) "arm64" else "x64"
}

// The parts of the Android app that don't need Android: links, server models, Xray config, components.
val sharedSourceList = layout.projectDirectory.file("shared-sources.txt")
val syncSharedSources = tasks.register<Sync>("syncSharedSources") {
    from(rootProject.layout.projectDirectory.dir("app/src/main/kotlin"))
    include(providers.fileContents(sharedSourceList).asText.get().lines().filter(String::isNotBlank))
    into(layout.buildDirectory.dir("generated/shared"))
}

val generateDesktopInfo = tasks.register<GenerateProjectInfoTask>("generateDesktopInfo") {
    packageName.set("app")
    projectName.set(ProjectConfig.PROJECT_NAME)
    versionName.set(ProjectConfig.VERSION_NAME)
    versionCode.set(getGitVersionCode())
    androidLibXrayLiteVersion.set(ProjectConfig.ANDROID_LIB_XRAY_LITE_VERSION)
    hevSocks5TunnelVersion.set(ProjectConfig.HEV_SOCKS5_TUNNEL_VERSION)
    outputDirectory.set(layout.buildDirectory.dir("generated/info"))
}

kotlin {
    compilerOptions.jvmTarget.set(JvmTarget.fromTarget(desktopJavaVersion.toString()))
    sourceSets.main {
        kotlin.srcDir(syncSharedSources)
        kotlin.srcDir(generateDesktopInfo)
    }
}

java {
    targetCompatibility = JavaVersion.toVersion(desktopJavaVersion)
    sourceCompatibility = JavaVersion.toVersion(desktopJavaVersion)
}

dependencies {
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.jna.platform)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.ktor.http)
    implementation(libs.miuix.ui)
    implementation(libs.miuix.icons.symbol)
    implementation(libs.snakeyaml.engine)
    // Brings the drawing library for every system, whichever one is named here.
    implementation("org.jetbrains.compose.desktop:desktop-jvm-$hostTarget:$composeVersion")
    testImplementation("junit:junit:4.13.2")
}

// packaging/package.py turns these jars into downloads for every system.
tasks.register<Sync>("stage") {
    group = "distribution"
    description = "Collects the app and its libraries in build/stage."
    from(tasks.jar)
    from(configurations.runtimeClasspath) {
        // Some libraries share a file name, so the group goes in front. The cache keeps files under
        // group/name/version/checksum/.
        eachFile {
            generateSequence(file) { it.parentFile }.elementAtOrNull(4)?.let { group -> name = "${group.name}.$name" }
        }
    }
    into(layout.buildDirectory.dir("stage"))
    duplicatesStrategy = DuplicatesStrategy.FAIL
}

tasks.register<JavaExec>("run") {
    group = "application"
    description = "Runs the desktop app on this computer. Needs XRAY_DIR, a folder with the Xray program."
    mainClass.set("desktop.MainKt")
    classpath(sourceSets.main.map { it.runtimeClasspath })
}
