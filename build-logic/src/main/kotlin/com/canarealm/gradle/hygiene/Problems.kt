package com.canarealm.gradle.hygiene

import java.io.File
import org.gradle.api.GradleException

internal const val MAX_LISTED_PROBLEMS = 50

internal fun File.pathFrom(root: File): String = relativeTo(root).invariantSeparatorsPath

internal fun failOn(problems: List<String>, what: String) {
    if (problems.isEmpty()) {
        return
    }
    val listed = problems.take(MAX_LISTED_PROBLEMS).joinToString("\n") { "  $it" }
    val more = if (problems.size > MAX_LISTED_PROBLEMS) "\n  ... and ${problems.size - MAX_LISTED_PROBLEMS} more" else ""
    throw GradleException("${problems.size} $what:\n$listed$more")
}
