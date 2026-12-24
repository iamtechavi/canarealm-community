package com.canarealm.gradle.hygiene

internal data class MarkdownLink(val line: Int, val target: String)

internal class MarkdownDocument(text: String) {

    val anchors: Set<String>
    val links: List<MarkdownLink>

    init {
        val lines = text.lines()
        val prose = StringBuilder()
        val slugs = mutableListOf<String>()
        var fence: String? = null
        var previous = ""
        for (line in lines) {
            val trimmed = line.trimStart()
            val opener = fenceOpener.find(trimmed)?.value
            if (fence != null) {
                if (opener != null && opener.startsWith(fence) && trimmed.trim().all { it == fence!![0] }) {
                    fence = null
                }
                prose.append('\n')
                previous = ""
                continue
            }
            if (opener != null && line.length - trimmed.length <= 3) {
                fence = opener
                prose.append('\n')
                previous = ""
                continue
            }
            val atx = atxHeading.matchEntire(line)
            if (atx != null) {
                slugs += atx.groupValues[2]
            } else if (setextUnderline.matches(line) && previous.isNotBlank() && !previous.trimStart().startsWith("|") &&
                !listItem.containsMatchIn(previous) && atxHeading.matchEntire(previous) == null) {
                slugs += previous.trim()
            }
            htmlAnchor.findAll(line).forEach { slugs += "\u0000" + it.groupValues[1] }
            prose.append(inlineCode.replace(line) { " ".repeat(it.value.length) }).append('\n')
            previous = line
        }
        anchors = uniqueSlugs(slugs)
        val proseText = prose.toString()
        val found = mutableListOf<MarkdownLink>()
        for (match in inlineLink.findAll(proseText)) {
            found += MarkdownLink(lineOf(proseText, match.groups[1]!!.range.first), match.groupValues[1])
        }
        for (match in referenceDefinition.findAll(proseText)) {
            found += MarkdownLink(lineOf(proseText, match.groups[1]!!.range.first), match.groupValues[1])
        }
        for (match in htmlHref.findAll(proseText)) {
            found += MarkdownLink(lineOf(proseText, match.groups[1]!!.range.first), match.groupValues[1])
        }
        links = found.sortedBy { it.line }
    }

    private fun lineOf(text: String, index: Int): Int = text.substring(0, index).count { it == '\n' } + 1

    private fun uniqueSlugs(headings: List<String>): Set<String> {
        val seen = mutableMapOf<String, Int>()
        val result = linkedSetOf<String>()
        for (heading in headings) {
            if (heading.startsWith("\u0000")) {
                result += heading.substring(1)
                continue
            }
            val base = slug(heading)
            val count = seen[base]
            result += if (count == null) base else "$base-$count"
            seen[base] = (count ?: 0) + 1
        }
        return result
    }

    companion object {
        private val fenceOpener = Regex("^(`{3,}|~{3,})")
        private val atxHeading = Regex("^ {0,3}(#{1,6})\\s+(.*?)(\\s+#+)?\\s*$")
        private val setextUnderline = Regex("^ {0,3}(=+|-+)\\s*$")
        private val listItem = Regex("^\\s*([-*+]|[0-9]+[.)])\\s")
        private val htmlAnchor = Regex("<a\\s+(?:id|name)=\"([^\"]+)\"")
        private val inlineCode = Regex("(`+)(?:(?!\\1).)+?\\1")
        private val inlineLink = Regex("!?\\[(?:[^\\[\\]]|\\[[^\\[\\]]*\\])*\\]\\(\\s*<?([^\\s()<>]+)>?(?:\\s+\"[^\"]*\")?\\s*\\)")
        private val referenceDefinition = Regex("(?m)^ {0,3}\\[[^\\]]+\\]:\\s*<?([^\\s>]+)>?")
        private val htmlHref = Regex("<a\\s[^>]*href=\"([^\"]+)\"")
        private val markdownLink = Regex("!?\\[([^\\]]*)\\]\\([^)]*\\)")
        private val htmlTag = Regex("<[^>]*>")
        private val notSlugChar = Regex("[^\\p{L}\\p{M}\\p{N}\\p{Pc} -]")

        fun slug(heading: String): String {
            var text = markdownLink.replace(heading) { it.groupValues[1] }
            text = htmlTag.replace(text, "")
            text = text.lowercase()
            text = notSlugChar.replace(text, "")
            return text.replace(' ', '-')
        }
    }
}
