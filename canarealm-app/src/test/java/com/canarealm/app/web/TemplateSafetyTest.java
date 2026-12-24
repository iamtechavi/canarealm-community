// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class TemplateSafetyTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates");
    private static final Path ASSETS = Path.of("src/main/resources/static/assets");
    private static final Pattern LOCAL_FONT =
            Pattern.compile("url\\(\"(vendor/[a-z0-9.-]+/[A-Za-z0-9-]+\\.woff2)\"\\) format\\(\"woff2\"\\)");
    private static final List<Pattern> FORBIDDEN = List.of(
            Pattern.compile("th:utext"),
            Pattern.compile("\\[\\("),
            Pattern.compile("__\\$\\{"),
            Pattern.compile("\\sstyle\\s*="),
            Pattern.compile("<style", Pattern.CASE_INSENSITIVE),
            Pattern.compile("<script(?![^>]*\\ssrc=|[^>]*\\sth:src=)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\son[a-z]+\\s*=", Pattern.CASE_INSENSITIVE),
            Pattern.compile("th:on[a-z]+", Pattern.CASE_INSENSITIVE),
            Pattern.compile("javascript:", Pattern.CASE_INSENSITIVE),
            Pattern.compile("hx-on"),
            Pattern.compile("(src|href|action)\\s*=\\s*\"(@\\{)?(https?:)?//"),
            Pattern.compile("<!--"));

    @Test
    void templatesNeverWriteUnescapedTextInlineScriptsOrStylesOrRemoteAssets() throws IOException {
        List<Path> templates = files(TEMPLATES, ".html");
        assertThat(templates).hasSizeGreaterThan(15);
        for (Path template : templates) {
            String text = Files.readString(template);
            for (Pattern pattern : FORBIDDEN) {
                assertThat(pattern.matcher(text).find()).as(template + " must not contain " + pattern).isFalse();
            }
        }
    }

    @Test
    void theOwnScriptsAndStylesheetHaveNoEvalNoInlineStylesAndNoComments() throws IOException {
        List<Path> scripts = ownAssets(".js");
        List<Path> sheets = ownAssets(".css");
        assertThat(scripts).extracting(path -> path.getFileName().toString())
                .containsExactlyInAnyOrder("canarealm.js", "theme.js");
        assertThat(sheets).extracting(path -> path.getFileName().toString()).containsExactly("canarealm.css");

        for (Path path : scripts) {
            assertThat(Files.readString(path)).as(path.toString()).doesNotContain("eval(").doesNotContain("new Function")
                    .doesNotContain("innerHTML").doesNotContain("outerHTML").doesNotContain("insertAdjacentHTML")
                    .doesNotContain("document.write").doesNotContain(".style").doesNotContain("cssText")
                    .doesNotContain("//").doesNotContain("/*");
        }
        for (Path path : sheets) {
            String css = Files.readString(path);
            assertThat(css).as(path.toString()).doesNotContain("/*").doesNotContain("@import")
                    .doesNotContain("expression(");
            assertThat(LOCAL_FONT.matcher(css).replaceAll("")).as(path + " may only load vendored woff2 fonts")
                    .doesNotContain("url(");
        }
    }

    @Test
    void theFontsOfTheStylesheetAreVendoredFiles() throws IOException {
        Matcher font = LOCAL_FONT.matcher(Files.readString(ASSETS.resolve("canarealm.css")));
        List<String> fonts = new ArrayList<>();
        while (font.find()) {
            fonts.add(font.group(1));
            assertThat(ASSETS.resolve(font.group(1))).as(font.group()).isRegularFile();
        }
        assertThat(fonts).containsExactly("vendor/geist-1.10.0/Geist-Variable.woff2",
                "vendor/geist-1.10.0/GeistMono-Variable.woff2");
    }

    @Test
    void iconGlyphsOfTheStylesheetHaveAnEmptyAlternativeTextForScreenReaders() throws IOException {
        String css = Files.readString(ASSETS.resolve("canarealm.css"));
        Matcher glyph = Pattern.compile("content: (\"\\\\e[0-9a-f]{3}\"|var\\(--[a-z-]+\\))( / \"\")?;").matcher(css);
        int silent = 0;
        while (glyph.find()) {
            if (glyph.group(2) == null) {
                assertThat(css.substring(glyph.end()).stripLeading()).as(glyph.group())
                        .startsWith("content: " + glyph.group(1) + " / \"\";");
            } else {
                silent++;
            }
        }
        assertThat(silent).isGreaterThan(5);
    }

    @Test
    void theThemeIsSetBeforeTheFirstPaintByABlockingScriptOfItsOwn() throws IOException {
        for (String template : List.of("fragments/page.html", "error-head.html")) {
            String text = Files.readString(TEMPLATES.resolve(template));
            String head = text.substring(text.indexOf("<head"), text.indexOf("</head>"));
            int theme = head.indexOf("<script th:src=\"@{/assets/theme.js}\"></script>");
            assertThat(theme).as(template).isPositive().isLessThan(head.indexOf("rel=\"stylesheet\""));
            assertThat(head).as(template).doesNotContain("vendor/pico");
        }
        String theme = Files.readString(ASSETS.resolve("theme.js"));
        assertThat(theme).contains("classList.add(\"js\")").contains("localStorage.getItem(\"canarealm.theme\")")
                .contains("prefers-color-scheme: dark").contains("setAttribute(\"data-theme\"").contains("try {");
        String page = Files.readString(TEMPLATES.resolve("fragments/page.html"));
        assertThat(page).contains("<script th:src=\"@{/assets/canarealm.js}\" defer></script>")
                .contains("<script th:src=\"@{/assets/vendor/htmx-2.0.11/htmx.min.js}\" defer></script>");
    }

    @Test
    void htmxIsConfiguredWithoutEvalInlineStylesOrHistoryCopies() throws IOException {
        String page = Files.readString(TEMPLATES.resolve("fragments/page.html"));

        assertThat(page).contains("\"includeIndicatorStyles\":false").contains("\"allowEval\":false")
                .contains("\"allowScriptTags\":false").contains("\"selfRequestsOnly\":true")
                .contains("\"historyCacheSize\":0");
    }

    private static List<Path> ownAssets(String suffix) throws IOException {
        return files(ASSETS, suffix).stream().filter(path -> !path.startsWith(ASSETS.resolve("vendor"))).toList();
    }

    private static List<Path> files(Path root, String suffix) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(path -> path.toString().endsWith(suffix)).sorted().toList();
        }
    }
}
