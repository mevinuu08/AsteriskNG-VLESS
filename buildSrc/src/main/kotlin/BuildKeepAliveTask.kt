// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.File
import javax.inject.Inject

/**
 * Compiles the keep-alive daemon. It runs as root, so it is always built from the source in this
 * repository and never committed as a binary.
 */
abstract class BuildKeepAliveTask : DefaultTask() {
    @get:Inject
    abstract val execOperations: ExecOperations

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Internal
    abstract val crateDirectory: DirectoryProperty

    @get:Input
    abstract val minSdk: Property<Int>

    @get:Input
    abstract val ndkVersion: Property<String>

    @get:Internal
    abstract val ndkDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    init {
        group = "build"
        description = "Build the keep-alive daemon for Android from rust_keepalive."
    }

    @TaskAction
    fun build() {
        val target = NdkAbiTarget.Arm64
        val clang = findNdkClang(ndkDirectory.get().asFile, target, minSdk.get())
        val archiver = clang.resolveSibling(if (clang.extension == "cmd") "llvm-ar.exe" else "llvm-ar")
        val crate = crateDirectory.get().asFile
        val cargoHome = System.getenv("CARGO_HOME")?.let(::File)
            ?: File(System.getProperty("user.home"), ".cargo")
        val targetDir = temporaryDir.resolve("target")
        val pathMappings = listOf(
            targetDir.absolutePath to "/target",
            crate.absolutePath to "/rust_keepalive",
            cargoHome.absolutePath to "/cargo",
        )
        val envSuffix = target.clangTarget.replace('-', '_')

        execOperations.exec {
            workingDir = crate
            environment("CARGO_TARGET_DIR", targetDir.absolutePath)
            environment("CARGO_TARGET_${envSuffix.uppercase()}_LINKER", clang.absolutePath)
            environment("CC_$envSuffix", clang.absolutePath)
            environment("AR_$envSuffix", archiver.absolutePath)
            // Keeps the builder's folder names out of the binary, so equal sources give equal files.
            environment(
                "CARGO_ENCODED_RUSTFLAGS",
                pathMappings.joinToString("\u001f") { (from, to) -> "--remap-path-prefix=$from=$to" },
            )
            environment(
                "CFLAGS_$envSuffix",
                pathMappings.joinToString(" ") { (from, to) -> "-ffile-prefix-map=$from=$to" },
            )
            commandLine(
                findCargo(cargoHome), "build", "--release", "--locked", "--target", target.clangTarget,
            )
        }

        val built = targetDir.resolve("${target.clangTarget}/release/asterisk-keepalive")
        if (!built.isFile || built.length() <= 0) {
            throw GradleException("The keep-alive daemon was not built: ${built.absolutePath}")
        }
        built.copyTo(
            outputDirectory.get().asFile.resolve("${target.androidAbi}/libasterisk_keepalive.so"),
            overwrite = true,
        )
    }

    private fun findCargo(cargoHome: File): String {
        val name = if (ndkHostTag().startsWith("windows")) "cargo.exe" else "cargo"
        val onPath = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, name) }
        return (onPath + cargoHome.resolve("bin/$name")).firstOrNull(File::canExecute)?.absolutePath
            ?: throw GradleException("Rust is needed to build the keep-alive daemon. Install it from https://rustup.rs")
    }
}
