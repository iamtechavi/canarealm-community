import com.canarealm.gradle.hygiene.DeployVersionsCheck
import com.canarealm.gradle.hygiene.NoCommentsCheck
import com.canarealm.gradle.hygiene.PublicDocsCheck
import com.canarealm.gradle.hygiene.SourceHeaderCheck

plugins {
    base
}

val notSources = listOf(
    "**/build/**", "**/.gradle/**", "**/.git/**", "**/.idea/**", "**/.kotlin/**", "**/out/**", "**/node_modules/**",
    "data/**", "*/data/**", "docs/private/**", "gradle/wrapper/**", "**/static/assets/vendor/**",
)

val modulesWithoutLicense: List<String> = layout.projectDirectory.asFile.listFiles().orEmpty()
    .filter { it.isDirectory && it.name.startsWith("canarealm-") && it.resolve("build.gradle.kts").isFile }
    .filterNot { it.resolve("LICENSE").isFile }
    .map { it.name }
    .sorted()

val checkModuleLicenses = tasks.register("checkModuleLicenses") {
    group = "verification"
    description = "Checks that every module folder has its own LICENSE file."
    val missing = modulesWithoutLicense
    doLast {
        if (missing.isNotEmpty()) {
            throw GradleException("Every module needs its own LICENSE file; missing in: " +
                missing.joinToString(", "))
        }
    }
}

val spdxLine = Regex("(?m)^SPDX-License-Identifier: (\\S+)$")
val moduleLicenses: Map<String, String> = layout.projectDirectory.asFile.listFiles().orEmpty()
    .filter { it.isDirectory && it.resolve("LICENSE").isFile }
    .sortedBy { it.name }
    .associate { folder ->
        val text = providers.fileContents(layout.projectDirectory.file("${folder.name}/LICENSE")).asText.get()
        "${folder.name}/" to (spdxLine.find(text)?.groupValues?.get(1) ?: "Apache-2.0")
    }
    .filterValues { it != "Apache-2.0" }

fun repositoryFiles(vararg patterns: String) = fileTree(layout.projectDirectory) {
    include(*patterns)
    exclude(notSources)
}

val checkSourceHeaders = tasks.register<SourceHeaderCheck>("checkSourceHeaders") {
    group = "verification"
    description = "Checks that every Java file starts with its SPDX license identifier and the copyright line."
    sources.from(repositoryFiles("**/*.java"))
    rootDirectory = layout.projectDirectory
    licenses.putAll(moduleLicenses)
    defaultLicense = "Apache-2.0"
    copyrightHolder = "Techavi"
}

val checkNoComments = tasks.register<NoCommentsCheck>("checkNoComments") {
    group = "verification"
    description = "Checks that source, build, script, workflow, deployment and template files carry no comments."
    sources.from(repositoryFiles(
        "**/*.java", "**/*.kt", "**/*.kts", "**/*.yml", "**/*.yaml", "**/*.sql", "**/*.properties", "**/*.sh",
        "**/*.tpl", "**/*.toml", "**/src/main/resources/templates/**/*.html", "**/src/main/resources/static/**/*.js",
        "**/src/main/resources/static/**/*.css", "deploy/**/*.txt", "**/Caddyfile", "**/*.env.example",
        "**/.env.example", "**/.helmignore", "**/Dockerfile",
    ))
    rootDirectory = layout.projectDirectory
    markerFolders = listOf("docker/keycloak/")
    markers = listOf("# LAB ONLY")
}

val checkPublicDocs = tasks.register<PublicDocsCheck>("checkPublicDocs") {
    group = "verification"
    description = "Checks the public docs: relative links and anchors resolve, no private folder, no internal planning words."
    documents.from(repositoryFiles("**/*.md"))
    rootDirectory = layout.projectDirectory
    privateFolders = listOf("docs/private")
    forbiddenPatterns = listOf(
        "(?i)\\bweek[\\s-]*[0-9]+",
        "\\bW[0-9]{1,2}\\b",
    )
}

val checkDeployVersions = tasks.register<DeployVersionsCheck>("checkDeployVersions") {
    group = "verification"
    description = "Checks that the Helm chart and the Compose files name the version this build releases."
    projectVersion = project.version.toString()
    imageRepository = "ghcr.io/iamtechavi/canarealm"
    chart = layout.projectDirectory.file("deploy/helm/canarealm/Chart.yaml")
    stampedFiles.from(layout.projectDirectory.file("deploy/compose/docker-compose.yml"),
        layout.projectDirectory.file("deploy/compose/.env.example"))
    rootDirectory = layout.projectDirectory
}

tasks.named("check") {
    dependsOn(checkModuleLicenses, checkSourceHeaders, checkNoComments, checkPublicDocs, checkDeployVersions)
}
