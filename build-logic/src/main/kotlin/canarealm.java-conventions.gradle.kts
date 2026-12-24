import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent

plugins {
    java
}

val javaVersion: Int = providers.gradleProperty("javaVersion").orNull?.toIntOrNull()
    ?: throw GradleException("Set javaVersion (for example javaVersion=25) in the root gradle.properties")

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(javaVersion)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release = javaVersion
    options.encoding = "UTF-8"
    options.compilerArgs.add("-parameters")
}

testing {
    suites.withType<JvmTestSuite>().configureEach {
        useJUnitJupiter(libs.findVersion("junit").get().requiredVersion)
        dependencies {
            implementation(libs.findLibrary("assertjCore").get())
        }
    }
}

tasks.withType<Test>().configureEach {
    testLogging {
        events(TestLogEvent.PASSED, TestLogEvent.SKIPPED, TestLogEvent.FAILED)
        exceptionFormat = TestExceptionFormat.FULL
        showCauses = true
        showStackTraces = true
    }
}

val moduleLicense = layout.projectDirectory.file("LICENSE")
val repositoryNotice = rootDir.resolve("NOTICE")

tasks.withType<Jar>().configureEach {
    manifest {
        attributes(
            "Implementation-Title" to project.name,
            "Implementation-Version" to project.version.toString(),
        )
    }
    metaInf {
        from(moduleLicense)
        from(repositoryNotice)
    }
}
