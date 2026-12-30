import com.canarealm.gradle.hygiene.ArchiveContentCheck
import com.canarealm.gradle.hygiene.VendoredAssetsCheck
import com.google.cloud.tools.jib.gradle.JibTask
import org.springframework.boot.gradle.tasks.run.BootRun

plugins {
    id("canarealm.java-conventions")
    id("canarealm.integration-tests")
    `java-test-fixtures`
    alias(libs.plugins.springBoot)
    alias(libs.plugins.gitProperties)
    alias(libs.plugins.jib)
}

description = "Canarealm application: the Spring Boot assembly of canarealm-core and the extension modules present."

val autoConfigurationImports = "src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports"
val extensionModules = configurations.dependencyScope("extensionModules") {
    description = "Sibling modules with Spring Boot auto-configurations, added at run time only"
}
listOf("runtimeClasspath", "productionRuntimeClasspath").forEach { name ->
    configurations.named(name) {
        extendsFrom(extensionModules.get())
    }
}
val extensionProjects = rootProject.subprojects.filter { it != project && it.file(autoConfigurationImports).isFile }

dependencies {
    implementation(platform(libs.springBootDependencies))
    annotationProcessor(platform(libs.springBootDependencies))

    implementation(project(":canarealm-core"))
    extensionProjects.forEach { add(extensionModules.name, project(it.path)) }

    implementation(libs.springBootWebmvc)
    implementation(libs.springBootActuator)
    implementation(libs.springBootValidation)
    implementation(libs.springBootRestclient)
    implementation(libs.springBootJdbc)
    implementation(libs.springBootFlyway)
    implementation(libs.springBootMail)
    implementation(libs.springBootThymeleaf)
    implementation(libs.springBootSecurity)
    implementation(libs.springBootSecurityOauth2Client)
    implementation(libs.javaDiffUtils)
    runtimeOnly(libs.micrometerRegistryPrometheus)
    runtimeOnly(libs.h2)
    runtimeOnly(libs.postgresql)
    runtimeOnly(libs.flywayPostgresql)
    annotationProcessor(libs.springBootConfigurationProcessor)

    testFixturesImplementation(platform(libs.springBootDependencies))
    testFixturesImplementation(project(":canarealm-core"))
    testFixturesImplementation(libs.springBootJdbc)
    testFixturesImplementation(libs.springBootFlyway)

    testImplementation(libs.springBootTest)
    testImplementation(libs.archunit)
    testImplementation(libs.greenmailJunit5) {
        exclude(group = "junit", module = "junit")
        exclude(group = "org.eclipse.angus", module = "jakarta.mail")
    }
}

springBoot {
    mainClass = "com.canarealm.app.CanarealmApplication"
    buildInfo {
        excludes = setOf("time")
    }
}

gitProperties {
    keys = listOf("git.branch", "git.commit.id", "git.commit.id.abbrev", "git.commit.time", "git.dirty")
    dateFormatTimeZone = "UTC"
    failOnNoGitDirectory = false
}

tasks.generateGitProperties {
    val gitPropertiesFile = output
    outputs.upToDateWhen { false }
    outputs.cacheIf { false }
    doFirst { gitPropertiesFile.get().asFile.delete() }
}

normalization {
    runtimeClasspath {
        ignore("git.properties")
    }
}

val labConfigDir = layout.settingsDirectory.dir("docker/keycloak/canarealm")

tasks.named<BootRun>("bootRun") {
    val folder = labConfigDir.asFile.absolutePath
    environment("SPRING_CONFIG_ADDITIONAL_LOCATION",
        providers.environmentVariable("SPRING_CONFIG_ADDITIONAL_LOCATION").getOrElse("file:$folder/"))
}

val verifyNoLabValuesInJar = tasks.register<ArchiveContentCheck>("verifyNoLabValuesInJar") {
    group = "verification"
    description = "Checks that the executable jar holds no lab profile file and no lab secrets."
    archive = tasks.bootJar.flatMap { it.archiveFile }
    forbiddenFileNames = listOf("application-local.yml", "application-local.yaml", "application-local.properties")
    scannedEntries = "(BOOT-INF/classes/|META-INF/).*\\.(ya?ml|properties|json|factories|txt)"
    nestedArchives = "BOOT-INF/lib/canarealm-[^/]*\\.jar"
    nestedScannedEntries = ".*\\.(ya?ml|properties|json|factories|txt)"
    forbiddenText = listOf("-lab-secret", "-lab-password", "@lab.local", "localhost:8180", "{noop}canarealm")
}

val checkVendoredAssets = tasks.register<VendoredAssetsCheck>("checkVendoredAssets") {
    group = "verification"
    description = "Checks the vendored static files against their pinned SHA-256 values."
    vendorDirectory = layout.projectDirectory.dir("src/main/resources/static/assets/vendor")
    pins.put("htmx-2.0.11/htmx.min.js", "d6fdc75f204e6bdefa99b69bf1e6d4ac69b8a364f77929f45c13476b4000f717")
    pins.put("geist-1.10.0/Geist-Variable.woff2", "67bf41ef6cef0fc7d3e1e5abe1e04e1e1d4ba0792ae2da13658b72c1b6b7c2ef")
    pins.put("geist-1.10.0/GeistMono-Variable.woff2", "a3046bc79f8898944237f1a313717eb814d269de934e00f8ab9501d473f84c6e")
    pins.put("primeicons-7.0.0/primeicons.css", "deaffeeecc7da86b2329ac9d565877306603999be0c4d436da8f2eb2f161d89b")
    pins.put("primeicons-7.0.0/fonts/primeicons.woff2", "9eea6e0bcb974ec568fdcb1eec182d3b5383a3a23899a690140b2c0167886882")
    unpinnedFileNames = setOf("LICENSE.txt")
    documentation = layout.settingsDirectory.file("docs/development.md")
}

tasks.check {
    dependsOn(verifyNoLabValuesInJar, checkVendoredAssets)
}

val officialImage = "ghcr.io/iamtechavi/canarealm"
val imageVersion: String = project.version.toString()
val imageName: Provider<String> = providers.gradleProperty("canarealm.image")
    .orElse(providers.environmentVariable("CANAREALM_IMAGE_REPOSITORY"))
    .orElse(if (extensionProjects.isEmpty()) "canarealm-community" else officialImage)
val imageReference: Provider<String> = imageName.map { "$it:$imageVersion" }
val gitRevision: Provider<String> = providers.exec {
    commandLine("git", "rev-parse", "--verify", "-q", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim() }
val gitCommitTime: Provider<String> = providers.exec {
    commandLine("git", "log", "-1", "--format=%cd", "--date=format-local:%Y-%m-%dT%H:%M:%SZ")
    environment("TZ", "UTC")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim().ifEmpty { "1970-01-01T00:00:00Z" } }

val baseImageFile = layout.projectDirectory.file("src/jib/base-image/Dockerfile")
val baseImage: String = providers.fileContents(baseImageFile).asText.get().lineSequence().map { it.trim() }
    .firstOrNull { it.startsWith("FROM ") }?.removePrefix("FROM ")?.trim()
    ?.takeIf { Regex("[^@\\s]+@sha256:[a-f0-9]{64}").matches(it) }
    ?: throw GradleException("${baseImageFile.asFile} must hold one line 'FROM <image>@sha256:<digest>'")
val dockerExecutable: String = (providers.environmentVariable("PATH").getOrElse("").split(File.pathSeparator) +
    listOf("/usr/local/bin", "/opt/homebrew/bin", "/usr/bin"))
    .filter { it.isNotEmpty() }.map { File(it, "docker") }.firstOrNull { it.canExecute() }?.absolutePath ?: "docker"

val spdxLine = Regex("(?m)^SPDX-License-Identifier: (\\S+)$")
val moduleLicenses: Map<String, File> = rootProject.subprojects.map { it.file("LICENSE") }.filter { it.isFile }
    .groupBy { file ->
        spdxLine.find(providers.fileContents(layout.settingsDirectory.file(file.relativeTo(rootDir).invariantSeparatorsPath))
            .asText.get())?.groupValues?.get(1) ?: "Apache-2.0"
    }
    .mapValues { (_, files) -> files.minBy { it.path } }
    .toSortedMap()
val imageLicenses: String = moduleLicenses.keys.joinToString(" AND ")

val jibExtra = layout.buildDirectory.dir("jib-extra")
val prepareJibExtra = tasks.register<Sync>("prepareJibExtra") {
    description = "Collects the license files and the empty data folder for the container image."
    into(jibExtra)
    into("licenses") {
        from(layout.settingsDirectory.file("LICENSE.md"), layout.settingsDirectory.file("NOTICE"))
        moduleLicenses.forEach { (id, file) ->
            from(file) {
                rename { "LICENSE-${id.substringAfter("Ref-")}.txt" }
            }
        }
    }
    val dataDir = jibExtra.map { it.dir("data").asFile }
    doLast {
        dataDir.get().mkdirs()
    }
}

jib {
    from {
        image = baseImage
        platforms {
            platform {
                architecture = "amd64"
                os = "linux"
            }
            platform {
                architecture = "arm64"
                os = "linux"
            }
        }
    }
    to {
        setImage(imageReference)
    }
    dockerClient {
        executable = dockerExecutable
    }
    extraDirectories {
        paths {
            path {
                setFrom(jibExtra)
                into = "/"
            }
        }
        permissions = mapOf("/data" to "777")
    }
    container {
        mainClass = "com.canarealm.app.CanarealmApplication"
        user = "65532:65532"
        ports = listOf("8190")
        volumes = listOf("/data")
        environment = mapOf(
            "CANAREALM_DATA_DIR" to "/data",
            "JDK_JAVA_OPTIONS" to "-XX:MaxRAMPercentage=50 -XX:+ExitOnOutOfMemoryError",
        )
        creationTime = gitCommitTime
        labels.putAll(mapOf(
            "org.opencontainers.image.title" to "Canarealm",
            "org.opencontainers.image.description" to "Watches a Keycloak realm and alerts on risky changes",
            "org.opencontainers.image.source" to "https://github.com/iamtechavi/canarealm-community",
            "org.opencontainers.image.version" to imageVersion,
            "org.opencontainers.image.licenses" to imageLicenses,
            "org.opencontainers.image.base.name" to baseImage.substringBefore('@'),
            "org.opencontainers.image.base.digest" to baseImage.substringAfter('@'),
        ))
        labels.put("org.opencontainers.image.revision", gitRevision)
        labels.put("org.opencontainers.image.created", gitCommitTime)
    }
}

tasks.withType<JibTask>().configureEach {
    dependsOn(prepareJibExtra)
    notCompatibleWithConfigurationCache("Jib 3.5 reads the project at execution time")
}

val jibTarget: Provider<String> = providers.systemProperty("jib.to.image").orElse(imageReference)
val gitStatus: Provider<String> = providers.exec {
    commandLine("git", "status", "--porcelain")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim() }
val withExtensions = extensionProjects.isNotEmpty()
tasks.named("jib") {
    val target = jibTarget
    val version = imageVersion
    val revision = gitRevision
    val status = gitStatus
    val extensions = withExtensions
    val official = officialImage
    doFirst {
        val image = target.get()
        val local = image.startsWith("localhost:") || image.startsWith("127.0.0.1:")
        if (!extensions && (image == official || image.startsWith("$official:") || image.startsWith("$official@"))) {
            throw GradleException("Refusing to publish $image: this build has no extension modules, so it is not the" +
                " official image. Set -Pcanarealm.image or CANAREALM_IMAGE_REPOSITORY to your own repository")
        }
        if (!local && version.endsWith("-SNAPSHOT")) {
            throw GradleException("Refusing to publish $image: -SNAPSHOT versions are development builds. Release" +
                " builds take their version from the git tag: ./gradlew -Pversion=0.1.0 :canarealm-app:jib")
        }
        if (!local && !Regex("[0-9]+\\.[0-9]+\\.[0-9]+").matches(version)) {
            throw GradleException("Refusing to publish $image: $version is not a release version such as 0.1.0")
        }
        if (!local && revision.get().isEmpty()) {
            throw GradleException("Refusing to publish $image: there is no git commit, so the image would have no revision")
        }
        if (!local && status.get().isNotEmpty()) {
            throw GradleException("Refusing to publish $image: the working tree has changes that are not committed")
        }
    }
}

tasks.register("printVersion") {
    description = "Prints the project version (release builds set it with -Pversion=X.Y.Z)."
    val version = imageVersion
    doLast {
        println(version)
    }
}
