package com.canarealm.gradle.hygiene

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

@DisableCachingByDefault(because = "A fast check without outputs")
abstract class DeployVersionsCheck : DefaultTask() {

    @get:Input
    abstract val projectVersion: Property<String>

    @get:Input
    abstract val imageRepository: Property<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val chart: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val stampedFiles: ConfigurableFileCollection

    @get:Internal
    abstract val rootDirectory: DirectoryProperty

    @TaskAction
    fun check() {
        val root = rootDirectory.get().asFile
        val release = projectVersion.get().removeSuffix("-SNAPSHOT")
        val repository = imageRepository.get()
        val problems = mutableListOf<String>()
        val chartFile = chart.get().asFile
        val chartText = chartFile.readText()
        for (key in listOf("version", "appVersion")) {
            val value = Regex("(?m)^$key:[ \\t]*\"?([^\"\\s]+)\"?[ \\t]*$").find(chartText)?.groupValues?.get(1)
            if (value != release) {
                problems += "${chartFile.pathFrom(root)}: $key is ${value ?: "missing"}, expected $release"
            }
        }
        val reference = Regex(Regex.escape(repository) + ":([A-Za-z0-9_][A-Za-z0-9_.-]*)")
        for (file in stampedFiles.files.sorted()) {
            val path = file.pathFrom(root)
            val tags = reference.findAll(file.readText()).map { it.groupValues[1] }.toList()
            if (tags.isEmpty()) {
                problems += "$path: names no $repository:<version> image"
            }
            tags.filter { it != release }.forEach { problems += "$path: names $repository:$it, expected $repository:$release" }
        }
        failOn(problems, "places in the deployment files that do not name version $release")
        logger.lifecycle("Checked that the Helm chart and ${stampedFiles.files.size} deployment files name version $release")
    }
}
