package com.canarealm.gradle.hygiene

import java.security.MessageDigest
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

@DisableCachingByDefault(because = "A fast check without outputs")
abstract class VendoredAssetsCheck : DefaultTask() {

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val vendorDirectory: DirectoryProperty

    @get:Input
    abstract val pins: MapProperty<String, String>

    @get:Input
    abstract val unpinnedFileNames: SetProperty<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val documentation: RegularFileProperty

    @TaskAction
    fun check() {
        val directory = vendorDirectory.get().asFile
        val docFile = documentation.get().asFile
        val doc = docFile.readText()
        val pinned = pins.get()
        val problems = mutableListOf<String>()
        for ((path, expected) in pinned.toSortedMap()) {
            val file = directory.resolve(path)
            if (!file.isFile) {
                problems += "$path is pinned but missing"
            } else {
                val actual = sha256(file.readBytes())
                if (actual != expected) {
                    problems += "$path has SHA-256 $actual, but $expected is pinned"
                }
            }
            if (!doc.contains(expected)) {
                problems += "${docFile.name} does not list the pinned SHA-256 $expected of $path"
            }
        }
        val allowed = unpinnedFileNames.get()
        directory.walkTopDown().filter { it.isFile }.map { it.pathFrom(directory) }.sorted().forEach { path ->
            if (path !in pinned && path.substringAfterLast('/') !in allowed) {
                problems += "$path is vendored but has no pinned SHA-256"
            }
        }
        failOn(problems, "problems with the vendored static assets")
        logger.lifecycle("Checked the SHA-256 of ${pinned.size} vendored assets")
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
