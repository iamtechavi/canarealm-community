package com.canarealm.gradle.hygiene

import java.io.ByteArrayOutputStream
import java.io.File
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
abstract class PublicDocsCheck : DefaultTask() {

    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val documents: ConfigurableFileCollection

    @get:Internal
    abstract val rootDirectory: DirectoryProperty

    @get:Input
    abstract val privateFolders: ListProperty<String>

    @get:Input
    abstract val forbiddenPatterns: ListProperty<String>

    @TaskAction
    fun check() {
        val root = rootDirectory.get().asFile.canonicalFile
        val hidden = privateFolders.get()
        val patterns = forbiddenPatterns.get().map { Regex(it) }
        val parsed = mutableMapOf<File, MarkdownDocument>()
        fun document(file: File) = parsed.getOrPut(file) { MarkdownDocument(file.readText()) }
        val problems = mutableListOf<String>()
        var links = 0
        for (file in documents.files.map { it.canonicalFile }.sorted()) {
            val path = file.pathFrom(root)
            val text = file.readText()
            text.lines().forEachIndexed { index, line ->
                for (pattern in patterns) {
                    pattern.find(line)?.let { problems += "$path:${index + 1}: '${it.value}' must not be in a public doc" }
                }
                for (folder in hidden) {
                    if (line.contains(folder)) {
                        problems += "$path:${index + 1}: public docs must not mention $folder"
                    }
                }
            }
            for (link in document(file).links) {
                val target = link.target
                if (scheme.containsMatchIn(target) || target.startsWith("//")) {
                    continue
                }
                links++
                val hash = target.indexOf('#')
                val filePart = decode(if (hash >= 0) target.substring(0, hash) else target)
                val anchor = if (hash >= 0) decode(target.substring(hash + 1)) else ""
                val resolved = when {
                    filePart.isEmpty() -> file
                    filePart.startsWith("/") -> File(root, filePart.removePrefix("/")).canonicalFile
                    else -> File(file.parentFile, filePart).canonicalFile
                }
                val where = "$path:${link.line}: link to '$target'"
                if (resolved != root && !resolved.path.startsWith(root.path + File.separator)) {
                    problems += "$where points outside the repository"
                    continue
                }
                val relative = resolved.pathFrom(root)
                if (hidden.any { relative == it.trimEnd('/') || relative.startsWith(it.trimEnd('/') + "/") }) {
                    problems += "$where points into a private folder"
                    continue
                }
                if (!resolved.exists()) {
                    problems += "$where: $relative does not exist"
                    continue
                }
                if (anchor.isNotEmpty() && resolved.isFile && resolved.name.endsWith(".md") &&
                    anchor !in document(resolved).anchors) {
                    problems += "$where: $relative has no heading with the anchor #$anchor"
                }
            }
        }
        failOn(problems, "problems in the public docs")
        logger.lifecycle("Checked ${documents.files.size} public docs and $links relative links")
    }

    private fun decode(value: String): String {
        if (!value.contains('%')) {
            return value
        }
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%' && i + 2 < value.length) {
                val byte = value.substring(i + 1, i + 3).toIntOrNull(16)
                if (byte != null) {
                    out.write(byte)
                    i += 3
                    continue
                }
            }
            out.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return out.toString(Charsets.UTF_8)
    }

    private companion object {
        val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
    }
}
