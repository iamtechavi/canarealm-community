package com.canarealm.gradle.hygiene

import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

@DisableCachingByDefault(because = "A fast check without outputs")
abstract class ArchiveContentCheck : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val archive: RegularFileProperty

    @get:Input
    abstract val forbiddenFileNames: ListProperty<String>

    @get:Input
    abstract val scannedEntries: Property<String>

    @get:Input
    abstract val nestedArchives: Property<String>

    @get:Input
    abstract val nestedScannedEntries: Property<String>

    @get:Input
    abstract val forbiddenText: ListProperty<String>

    @TaskAction
    fun check() {
        val file = archive.get().asFile
        val names = forbiddenFileNames.get()
        val scanned = Regex(scannedEntries.get())
        val nested = Regex(nestedArchives.get())
        val nestedScanned = Regex(nestedScannedEntries.get())
        val texts = forbiddenText.get()
        val problems = mutableListOf<String>()
        var entries = 0
        var scannedCount = 0
        var nestedCount = 0
        fun inspect(name: String, shown: String, textPattern: Regex, content: () -> InputStream) {
            entries++
            if (name.substringAfterLast('/') in names) {
                problems += "$shown must not be in ${file.name}"
            }
            if (textPattern.matches(name)) {
                scannedCount++
                val text = content().use { String(it.readBytes(), Charsets.UTF_8) }
                texts.filter { text.contains(it) }.forEach { problems += "$shown contains '$it'" }
            }
        }
        ZipFile(file).use { zip ->
            for (entry in zip.entries().asSequence().filter { !it.isDirectory }) {
                inspect(entry.name, entry.name, scanned) { zip.getInputStream(entry) }
                if (nested.matches(entry.name)) {
                    nestedCount++
                    ZipInputStream(zip.getInputStream(entry)).use { jar ->
                        for (inner in generateSequence { jar.nextEntry }.filter { !it.isDirectory }) {
                            inspect(inner.name, "${entry.name}!/${inner.name}", nestedScanned) { NotClosing(jar) }
                        }
                    }
                }
            }
        }
        failOn(problems, "forbidden entries or values in ${file.name}")
        logger.lifecycle("Checked $entries entries of ${file.name} and of $nestedCount jars inside it, $scannedCount of" +
            " them as text: no lab files or lab values")
    }

    private class NotClosing(private val stream: InputStream) : InputStream() {
        override fun read(): Int = stream.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = stream.read(b, off, len)
        override fun close() = Unit
    }
}
