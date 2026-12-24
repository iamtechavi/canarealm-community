plugins {
    id("canarealm.java-conventions")
    `java-library`
    `java-test-fixtures`
}

description = "Canarealm open-source core (Apache-2.0): plain Java and Jackson, no Spring."

dependencies {
    api(platform(libs.jacksonBom))
    api(libs.jacksonDatabind)
}

val versionResourceDir = layout.buildDirectory.dir("generated/resources/canarealm-version")
val generateVersionResource = tasks.register<WriteProperties>("generateVersionResource") {
    description = "Writes the Canarealm version into a resource read by CanarealmVersion."
    destinationFile = versionResourceDir.map { it.file("com/canarealm/core/canarealm-version.properties") }
    property("version", project.version.toString())
}

sourceSets {
    main {
        resources.srcDir(files(versionResourceDir).builtBy(generateVersionResource))
    }
}

tasks.test {
    systemProperty("canarealm.expected-version", project.version.toString())
}
