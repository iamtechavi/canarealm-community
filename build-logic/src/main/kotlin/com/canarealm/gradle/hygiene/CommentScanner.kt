package com.canarealm.gradle.hygiene

internal data class Comment(val line: Int, val text: String)

internal object CommentScanner {

    private val blockScalar = Regex("(?:^|:\\s+|-\\s+)[|>][1-9+-]{0,2}$")
    private val runBlock = Regex("^\\s*(?:-\\s+)?run:\\s*[|>][1-9+-]{0,2}$")
    private val heredoc = Regex("<<(-?)\\s*(['\"]?)([A-Za-z_][A-Za-z0-9_]*)\\2")
    private val goTemplateComment = Regex("\\{\\{-?\\s*/\\*")

    fun scan(path: String, text: String): List<Comment> {
        val name = path.substringAfterLast('/')
        val helm = path.contains("/templates/") && path.contains("/helm/")
        return when {
            name.endsWith(".java") -> CLike(text, kotlin = false, js = false, lineComments = true).scan()
            name.endsWith(".kt") || name.endsWith(".kts") -> CLike(text, kotlin = true, js = false, lineComments = true).scan()
            name.endsWith(".js") -> CLike(text, kotlin = false, js = true, lineComments = true).scan()
            name.endsWith(".css") -> CLike(text, kotlin = false, js = false, lineComments = false).scan()
            name.endsWith(".sql") -> sql(text)
            name.endsWith(".html") -> html(text)
            name.endsWith(".yml") || name.endsWith(".yaml") ->
                yaml(text, path.startsWith(".github/")) + if (helm) goTemplate(text) else emptyList()
            name.endsWith(".tpl") || (helm && name.endsWith(".txt")) -> goTemplate(text) + hashLines(text)
            name.endsWith(".sh") -> shell(text)
            name.endsWith(".properties") -> properties(text)
            name.endsWith(".toml") || name == "Caddyfile" || name.endsWith(".env.example") -> hashOutsideQuotes(text)
            name == ".helmignore" || name == "Dockerfile" -> hashLines(text)
            else -> emptyList()
        }
    }

    private fun lineAt(text: String, index: Int): Int = text.substring(0, index).count { it == '\n' } + 1

    private fun restOfLine(text: String, index: Int): String {
        val end = text.indexOf('\n', index).let { if (it < 0) text.length else it }
        return text.substring(index, end).trim()
    }

    private fun html(text: String): List<Comment> =
        Regex("<!--").findAll(text).map { Comment(lineAt(text, it.range.first), restOfLine(text, it.range.first)) }.toList()

    private fun goTemplate(text: String): List<Comment> =
        goTemplateComment.findAll(text).map { Comment(lineAt(text, it.range.first), restOfLine(text, it.range.first)) }
            .toList()

    private fun hashLines(text: String): List<Comment> = text.lines().mapIndexedNotNull { index, line ->
        if (line.trimStart().startsWith("#")) Comment(index + 1, line.trim()) else null
    }

    private fun hashOutsideQuotes(text: String): List<Comment> = text.lines().mapIndexedNotNull { index, line ->
        var quote: Char? = null
        var found: Int? = null
        var j = 0
        while (j < line.length && found == null) {
            val c = line[j]
            if (quote != null) {
                if (c == '\\' && quote == '"') {
                    j++
                } else if (c == quote) {
                    quote = null
                }
            } else if (c == '"' || c == '\'' || c == '`') {
                quote = c
            } else if (c == '#' && (j == 0 || line[j - 1].isWhitespace())) {
                found = j
            }
            j++
        }
        found?.let { Comment(index + 1, line.substring(it).trim()) }
    }

    private fun properties(text: String): List<Comment> {
        val comments = mutableListOf<Comment>()
        var continued = false
        text.lines().forEachIndexed { index, line ->
            val trimmed = line.trimStart()
            val comment = !continued && (trimmed.startsWith("#") || trimmed.startsWith("!"))
            if (comment) {
                comments += Comment(index + 1, trimmed)
            }
            continued = !comment && (line.length - line.trimEnd('\\').length) % 2 == 1
        }
        return comments
    }

    private fun sql(text: String): List<Comment> {
        val comments = mutableListOf<Comment>()
        var i = 0
        var line = 1
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\n' -> {
                    line++
                    i++
                }
                c == '-' && text.startsWith("--", i) -> {
                    comments += Comment(line, restOfLine(text, i))
                    i = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                }
                c == '/' && text.startsWith("/*", i) -> {
                    comments += Comment(line, restOfLine(text, i))
                    val end = text.indexOf("*/", i + 2).let { if (it < 0) text.length else it + 2 }
                    line += text.substring(i, end).count { it == '\n' }
                    i = end
                }
                c == '\'' || c == '"' -> {
                    val end = text.indexOf(c, i + 1).let { if (it < 0) text.length else it + 1 }
                    line += text.substring(i, end).count { it == '\n' }
                    i = end
                }
                else -> i++
            }
        }
        return comments
    }

    private fun yaml(text: String, shellBlocks: Boolean): List<Comment> {
        val comments = mutableListOf<Comment>()
        val lines = text.lines()
        var blockIndent = -1
        var blockIsShell = false
        val shellLines = mutableListOf<Int>()
        fun flushShell() {
            if (shellLines.isNotEmpty()) {
                val body = shellLines.joinToString("\n") { lines[it - 1] }
                shell(body, allowShebang = false).forEach { comments += Comment(shellLines[it.line - 1], it.text) }
                shellLines.clear()
            }
        }
        lines.forEachIndexed { index, raw ->
            val number = index + 1
            val indent = raw.length - raw.trimStart(' ').length
            if (blockIndent >= 0) {
                if (raw.isBlank() || indent > blockIndent) {
                    if (blockIsShell) {
                        shellLines += number
                    }
                    return@forEachIndexed
                }
                flushShell()
                blockIndent = -1
            }
            val hash = yamlCommentStart(raw)
            if (hash >= 0) {
                comments += Comment(number, raw.substring(hash).trim())
            }
            val content = (if (hash >= 0) raw.substring(0, hash) else raw).trimEnd()
            if (blockScalar.containsMatchIn(content)) {
                blockIndent = indent
                blockIsShell = shellBlocks && runBlock.matches(content)
            }
        }
        flushShell()
        return comments
    }

    private fun yamlCommentStart(line: String): Int {
        var quote: Char? = null
        var j = 0
        while (j < line.length) {
            val c = line[j]
            if (quote == '"') {
                if (c == '\\') {
                    j++
                } else if (c == '"') {
                    quote = null
                }
            } else if (quote == '\'') {
                if (c == '\'') {
                    if (j + 1 < line.length && line[j + 1] == '\'') j++ else quote = null
                }
            } else if (c == '#' && (j == 0 || line[j - 1] == ' ' || line[j - 1] == '\t')) {
                return j
            } else if ((c == '"' || c == '\'') && startsYamlScalar(line, j)) {
                quote = c
            }
            j++
        }
        return -1
    }

    private fun startsYamlScalar(line: String, index: Int): Boolean {
        var k = index - 1
        while (k >= 0 && (line[k] == ' ' || line[k] == '\t')) k--
        if (k < 0) {
            return true
        }
        return when (line[k]) {
            '[', '{', ',' -> true
            ':', '-', '?' -> k < index - 1
            else -> false
        }
    }

    fun shell(text: String, allowShebang: Boolean = true): List<Comment> {
        val comments = mutableListOf<Comment>()
        val pending = ArrayDeque<Pair<String, Boolean>>()
        var quote: Char? = null
        var line = 1
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\n') {
                line++
                i++
                if (quote == null) {
                    while (pending.isNotEmpty() && i < text.length) {
                        val (word, tabs) = pending.first()
                        val end = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                        val body = text.substring(i, end)
                        if ((if (tabs) body.trimStart('\t') else body) == word) {
                            pending.removeFirst()
                        }
                        i = end + 1
                        line++
                    }
                }
                continue
            }
            if (quote == '\'') {
                if (c == '\'') quote = null
                i++
                continue
            }
            if (quote == '"') {
                if (c == '\\') {
                    if (i + 1 < text.length && text[i + 1] == '\n') line++
                    i += 2
                    continue
                }
                if (c == '"') quote = null
                i++
                continue
            }
            when {
                c == '\\' -> {
                    if (i + 1 < text.length && text[i + 1] == '\n') line++
                    i += 2
                }
                c == '\'' || c == '"' -> {
                    quote = c
                    i++
                }
                c == '#' && (i == 0 || text[i - 1] in " \t\n;|&(") -> {
                    if (!(allowShebang && i == 0 && text.startsWith("#!"))) {
                        comments += Comment(line, restOfLine(text, i))
                    }
                    i = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                }
                c == '<' && text.startsWith("<<", i) && !text.startsWith("<<<", i) -> {
                    val match = heredoc.matchAt(text, i)
                    if (match != null) {
                        pending.addLast(match.groupValues[3] to match.groupValues[1].isNotEmpty())
                        i = match.range.last + 1
                    } else {
                        i += 2
                    }
                }
                else -> i++
            }
        }
        return comments
    }

    private class CLike(
        private val s: String,
        private val kotlin: Boolean,
        private val js: Boolean,
        private val lineComments: Boolean,
    ) {
        private var i = 0
        private var line = 1
        private val comments = mutableListOf<Comment>()

        fun scan(): List<Comment> {
            code(untilBrace = false)
            return comments
        }

        private fun at(offset: Int): Char = if (i + offset < s.length) s[i + offset] else '\u0000'

        private fun advance() {
            if (s[i] == '\n') line++
            i++
        }

        private fun code(untilBrace: Boolean) {
            var depth = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    lineComments && c == '/' && at(1) == '/' -> {
                        comments += Comment(line, restOfLine(s, i))
                        while (i < s.length && s[i] != '\n') i++
                    }
                    c == '/' && at(1) == '*' -> {
                        comments += Comment(line, restOfLine(s, i))
                        i += 2
                        while (i < s.length && !(s[i] == '*' && at(1) == '/')) advance()
                        i = minOf(i + 2, s.length)
                    }
                    !js && c == '"' && at(1) == '"' && at(2) == '"' -> {
                        i += 3
                        string("\"\"\"", raw = kotlin, templates = kotlin)
                    }
                    c == '"' -> {
                        i++
                        string("\"", raw = false, templates = kotlin)
                    }
                    c == '\'' -> {
                        i++
                        string("'", raw = false, templates = false)
                    }
                    js && c == '`' -> {
                        i++
                        string("`", raw = false, templates = true)
                    }
                    untilBrace && c == '{' -> {
                        depth++
                        i++
                    }
                    untilBrace && c == '}' -> {
                        i++
                        if (depth == 0) {
                            return
                        }
                        depth--
                    }
                    else -> advance()
                }
            }
        }

        private fun string(delimiter: String, raw: Boolean, templates: Boolean) {
            while (i < s.length) {
                if (s.startsWith(delimiter, i)) {
                    i += delimiter.length
                    if (delimiter == "\"\"\"") {
                        while (i < s.length && s[i] == '"') i++
                    }
                    return
                }
                val c = s[i]
                when {
                    !raw && c == '\\' -> {
                        advance()
                        if (i < s.length) advance()
                    }
                    templates && c == '$' && at(1) == '{' -> {
                        i += 2
                        code(untilBrace = true)
                    }
                    c == '\n' && delimiter.length == 1 && delimiter != "`" -> {
                        advance()
                        return
                    }
                    else -> advance()
                }
            }
        }
    }
}
