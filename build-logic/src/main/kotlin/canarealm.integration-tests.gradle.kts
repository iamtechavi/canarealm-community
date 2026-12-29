import com.canarealm.gradle.testing.ContainerTestSlot

plugins {
    java
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

val mockitoAgent = configurations.dependencyScope("mockitoAgent")
val mockitoAgentClasspath = configurations.resolvable("mockitoAgentClasspath") {
    extendsFrom(mockitoAgent.get())
}

dependencies {
    add(mockitoAgent.name, platform(libs.findLibrary("springBootDependencies").get()))
    addProvider<MinimalExternalModuleDependency, ExternalModuleDependency>(mockitoAgent.name,
        libs.findLibrary("mockitoCore").get()) {
        isTransitive = false
    }
}

tasks.withType<Test>().configureEach {
    val agent: FileCollection = mockitoAgentClasspath.get()
    inputs.files(agent).withPropertyName("mockitoAgent").withNormalizer(ClasspathNormalizer::class)
    jvmArgumentProviders.add(CommandLineArgumentProvider { agent.files.map { "-javaagent:${it.absolutePath}" } })
}

val labRealmFile = layout.settingsDirectory.file("docker/keycloak/realm/shop-realm.json")
val staffRealmFile = layout.settingsDirectory.file("docker/keycloak/realm/staff-realm.json")
val partnersRealmFile = layout.settingsDirectory.file("docker/keycloak/realm/partners-realm.json")
val labConfigDir = layout.settingsDirectory.dir("docker/keycloak/canarealm")
val keycloakImage: String = providers.gradleProperty("keycloakImage").orNull?.trim()?.ifEmpty { null }
    ?: throw GradleException("Set keycloakImage (for example quay.io/keycloak/keycloak:26.8.3) in the root gradle.properties")
val containerTests = gradle.sharedServices.registerIfAbsent("containerTests", ContainerTestSlot::class) {
    maxParallelUsages = 1
}

testing {
    suites {
        register<JvmTestSuite>("integrationTest") {
            dependencies {
                implementation(project())
                implementation(libs.findLibrary("springBootTestcontainers").get())
                implementation(libs.findLibrary("testcontainersJunitJupiter").get())
                implementation(libs.findLibrary("testcontainersPostgresql").get())
                implementation(libs.findLibrary("testcontainersKeycloak").get())
                implementation(libs.findLibrary("springBootWebmvcTest").get())
                implementation(libs.findLibrary("springBootSecurityOauth2ClientTest").get())
            }
            targets.configureEach {
                testTask.configure {
                    description = "Runs the integration tests (real application contexts, HTTP calls and Testcontainers)."
                    shouldRunAfter(tasks.named("test"))
                    usesService(containerTests)
                    val realmFile: String = labRealmFile.asFile.absolutePath
                    val staffFile: String = staffRealmFile.asFile.absolutePath
                    val partnersFile: String = partnersRealmFile.asFile.absolutePath
                    val labConfigPath: String = labConfigDir.asFile.absolutePath
                    val image = keycloakImage
                    inputs.file(labRealmFile).withPropertyName("labRealmFile").withPathSensitivity(PathSensitivity.NONE)
                    inputs.file(staffRealmFile).withPropertyName("staffRealmFile").withPathSensitivity(PathSensitivity.NONE)
                    inputs.file(partnersRealmFile).withPropertyName("partnersRealmFile")
                        .withPathSensitivity(PathSensitivity.NONE)
                    inputs.dir(labConfigDir).withPropertyName("labConfigDir").withPathSensitivity(PathSensitivity.RELATIVE)
                    inputs.property("keycloakImage", image)
                    jvmArgumentProviders.add(CommandLineArgumentProvider {
                        listOf("-Dcanarealm.lab-realm-file=$realmFile", "-Dcanarealm.lab-staff-realm-file=$staffFile",
                            "-Dcanarealm.lab-partners-realm-file=$partnersFile",
                            "-Dcanarealm.lab-config-dir=$labConfigPath", "-Dcanarealm.keycloak-image=$image")
                    })
                }
            }
        }
    }
}

configurations.named("integrationTestImplementation") {
    extendsFrom(configurations.named("testImplementation").get())
}
configurations.named("integrationTestRuntimeOnly") {
    extendsFrom(configurations.named("testRuntimeOnly").get())
}

tasks.named<ProcessResources>("processIntegrationTestResources") {
    from(labConfigDir) {
        include("application-local.yml")
    }
}

tasks.named("check") {
    dependsOn(testing.suites.named("integrationTest"))
}
