package com.canarealm.gradle.hygiene

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

@DisableCachingByDefault(because = "A fast check without outputs")
abstract class NoCommentsCheck : DefaultTask() {

    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Internal
    abstract val rootDirectory: DirectoryProperty

    @get:Input
    abstract val markerFolders: ListProperty<String>

    @get:Input
    abstract val markers: ListProperty<String>

    @TaskAction
    fun check() {
        val root = rootDirectory.get().asFile
        val folders = markerFolders.get()
        val allowedMarkers = markers.get()
        val problems = mutableListOf<String>()
        for (file in sources.files.sorted()) {
            val path = file.pathFrom(root)
            val text = file.readText()
            val lines = text.lines()
            for (comment in CommentScanner.scan(path, text)) {
                if (!allowed(path, comment, lines, folders, allowedMarkers)) {
                    problems += "$path:${comment.line}: ${comment.text.take(100)}"
                }
            }
        }
        failOn(problems, "comments in source files (only SPDX and copyright headers, the lab markers and version" +
            " comments after pinned action SHAs are allowed)")
        logger.lifecycle("Checked ${sources.files.size} source files: no comments")
    }

    private fun allowed(path: String, comment: Comment, lines: List<String>, folders: List<String>,
                        allowedMarkers: List<String>): Boolean {
        val text = comment.text
        if (comment.line <= HEADER_LINES && (spdx.matches(text) || copyright.matches(text))) {
            return true
        }
        if (folders.any { path.startsWith(it) } && allowedMarkers.any { text.startsWith(it) }) {
            return true
        }
        return path.startsWith(".github/") && pinnedAction.matches(lines.getOrElse(comment.line - 1) { "" })
    }

    private companion object {
        const val HEADER_LINES = 3
        val spdx = Regex("^(//|#|--) SPDX-License-Identifier: \\S+$")
        val copyright = Regex("^(//|#|--) Copyright 20[0-9]{2}(-20[0-9]{2})? \\S.*$")
        val pinnedAction = Regex("^\\s*(-\\s+)?uses:\\s+[^\\s#@]+@[0-9a-f]{40}\\s+#\\s*v?[0-9]+(\\.[0-9]+)*\\s*$")
    }
}
