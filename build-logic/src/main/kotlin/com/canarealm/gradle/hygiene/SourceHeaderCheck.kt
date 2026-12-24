package com.canarealm.gradle.hygiene

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

@DisableCachingByDefault(because = "A fast check without outputs")
abstract class SourceHeaderCheck : DefaultTask() {

    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Internal
    abstract val rootDirectory: DirectoryProperty

    @get:Input
    abstract val licenses: MapProperty<String, String>

    @get:Input
    abstract val defaultLicense: Property<String>

    @get:Input
    abstract val copyrightHolder: Property<String>

    @TaskAction
    fun check() {
        val root = rootDirectory.get().asFile
        val byPrefix = licenses.get()
        val holder = copyrightHolder.get()
        val copyright = Regex("// Copyright 20[0-9]{2}(-20[0-9]{2})? " + Regex.escape(holder))
        val problems = mutableListOf<String>()
        for (file in sources.files.sorted()) {
            val path = file.pathFrom(root)
            val license = byPrefix.entries.firstOrNull { path.startsWith(it.key) }?.value ?: defaultLicense.get()
            val lines = file.readText().lines()
            val spdx = "// SPDX-License-Identifier: $license"
            if (lines.getOrNull(0) != spdx) {
                problems += "$path:1: expected '$spdx', found '${lines.getOrNull(0).orEmpty()}'"
            }
            if (!copyright.matches(lines.getOrNull(1).orEmpty())) {
                problems += "$path:2: expected '// Copyright <year> $holder', found '${lines.getOrNull(1).orEmpty()}'"
            }
        }
        failOn(problems, "Java files without the right SPDX and copyright header")
        logger.lifecycle("Checked the SPDX and copyright header of ${sources.files.size} Java files")
    }
}
