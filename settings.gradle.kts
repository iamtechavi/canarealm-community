pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "canarealm"

val modules = settingsDir.listFiles().orEmpty()
    .filter { it.isDirectory && it.name.startsWith("canarealm-") && it.resolve("build.gradle.kts").isFile }
    .map { it.name }
    .sorted()
require("canarealm-core" in modules && "canarealm-app" in modules) {
    "canarealm-core and canarealm-app are missing in $settingsDir"
}
include(*modules.toTypedArray())
