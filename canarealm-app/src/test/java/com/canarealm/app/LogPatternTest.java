// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.core.CoreConstants;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ansi.AnsiOutput;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.logging.logback.ColorConverter;
import org.springframework.boot.logging.logback.ExtendedWhitespaceThrowableProxyConverter;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

class LogPatternTest {

    private static final String PREFIX = "(INFO) (2026-12-20 15:42:15.644) (scheduling-1) (CheckRunner:46) ";

    private final AnsiOutput.Enabled ansi = AnsiOutput.getEnabled();

    @AfterEach
    void restoreAnsi() {
        AnsiOutput.setEnabled(ansi);
    }

    @Test
    void consoleLineWithoutTraceIdsLeavesTheTracePartOut() throws IOException {
        AnsiOutput.setEnabled(AnsiOutput.Enabled.NEVER);

        assertThat(format("logging.pattern.console", Map.of())).isEqualTo(PREFIX + "Check 1 of realm 'shop'\n");
    }

    @Test
    void consoleLineShowsTraceIdsFromTheMdc() throws IOException {
        AnsiOutput.setEnabled(AnsiOutput.Enabled.NEVER);

        assertThat(format("logging.pattern.console", Map.of("traceId", "4bf92f35", "spanId", "00f067aa")))
                .isEqualTo(PREFIX + "(4bf92f35,00f067aa) Check 1 of realm 'shop'\n");
    }

    @Test
    void consoleLineColoursTheLevelOnATerminal() throws IOException {
        AnsiOutput.setEnabled(AnsiOutput.Enabled.ALWAYS);

        assertThat(format("logging.pattern.console", Map.of())).startsWith("\u001b[32m(INFO)\u001b[0;39m (");
    }

    @Test
    void colouredConsoleLineWithoutTraceIdsHasNoEmptyColourCodes() throws IOException {
        AnsiOutput.setEnabled(AnsiOutput.Enabled.ALWAYS);

        assertThat(format("logging.pattern.console", Map.of()))
                .isEqualTo("\u001b[32m(INFO)\u001b[0;39m" + PREFIX.substring("(INFO)".length()) + "Check 1 of realm 'shop'\n");
    }

    @Test
    void colouredConsoleLineShowsTraceIdsInMagenta() throws IOException {
        AnsiOutput.setEnabled(AnsiOutput.Enabled.ALWAYS);

        assertThat(format("logging.pattern.console", Map.of("traceId", "4bf92f35", "spanId", "00f067aa")))
                .endsWith("(CheckRunner:46) \u001b[35m(4bf92f35,00f067aa) \u001b[0;39mCheck 1 of realm 'shop'\n");
    }

    @Test
    void fileLineHasTheSameLayoutWithoutColours() throws IOException {
        AnsiOutput.setEnabled(AnsiOutput.Enabled.ALWAYS);

        assertThat(format("logging.pattern.file", Map.of())).isEqualTo(PREFIX + "Check 1 of realm 'shop'\n");
        assertThat(format("logging.pattern.file", Map.of("traceId", "4bf92f35", "spanId", "00f067aa")))
                .isEqualTo(PREFIX + "(4bf92f35,00f067aa) Check 1 of realm 'shop'\n");
    }

    private static String format(String property, Map<String, String> mdc) throws IOException {
        LoggerContext context = new LoggerContext();
        Map<String, Supplier<?>> converters = new HashMap<>();
        converters.put("clr", ColorConverter::new);
        converters.put("wEx", ExtendedWhitespaceThrowableProxyConverter::new);
        context.putObject(CoreConstants.PATTERN_RULE_REGISTRY_FOR_SUPPLIERS, converters);

        PatternLayout layout = new PatternLayout();
        layout.setContext(context);
        layout.setPattern(pattern(property));
        layout.start();

        LoggingEvent event = new LoggingEvent();
        event.setLoggerName("com.canarealm.app.check.CheckRunner");
        event.setLevel(Level.INFO);
        event.setThreadName("scheduling-1");
        event.setMessage("Check 1 of realm 'shop'");
        event.setTimeStamp(LocalDateTime.of(2026, 12, 20, 15, 42, 15, 644_000_000)
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
        event.setCallerData(new StackTraceElement[] {
                new StackTraceElement("com.canarealm.app.check.CheckRunner", "run", "CheckRunner.java", 46)});
        event.setMDCPropertyMap(mdc);
        return layout.doLayout(event);
    }

    private static String pattern(String property) throws IOException {
        for (PropertySource<?> source : new YamlPropertySourceLoader().load("logging", new ClassPathResource("logging.yml"))) {
            Object value = source.getProperty(property);
            if (value != null) {
                return value.toString();
            }
        }
        throw new IllegalStateException(property + " is missing in logging.yml");
    }
}
