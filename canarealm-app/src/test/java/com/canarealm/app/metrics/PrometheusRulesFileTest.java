// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

class PrometheusRulesFileTest {

    private static final Path RULES = Path.of("../deploy/prometheus/canarealm-rules.yml");

    private static final Set<String> KNOWN = Set.of("canarealm_checks_total", "canarealm_check_duration_seconds",
            "canarealm_check_last_success_timestamp_seconds", "canarealm_problems_open", "canarealm_changes_total",
            "canarealm_alerts_sent_total", "canarealm_alerts_failed_total", "canarealm_alerts_pending",
            "canarealm_snapshot_size_bytes", "canarealm_canary_runs_total",
            "canarealm_canary_last_passed_timestamp_seconds", "canarealm_canary_last_outcome",
            "canarealm_undo_runs_total", "canarealm_license_phase", "canarealm_license_valid_until_timestamp_seconds",
            "canarealm_license_feature", "canarealm_realm_access", "canarealm_realms_watched");

    private static final Pattern METRIC = Pattern.compile("canarealm_[a-z_]+");

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rules() throws IOException {
        Map<String, Object> file = new Yaml().load(Files.readString(RULES));
        List<Map<String, Object>> rules = new ArrayList<>();
        for (Map<String, Object> group : (List<Map<String, Object>>) file.get("groups")) {
            assertThat((String) group.get("name")).startsWith("canarealm");
            rules.addAll((List<Map<String, Object>>) group.get("rules"));
        }
        return rules;
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyRuleHasAnExpressionADelayASeverityAndASummary() throws IOException {
        List<Map<String, Object>> rules = rules();

        assertThat(rules).hasSizeGreaterThanOrEqualTo(10);
        for (Map<String, Object> rule : rules) {
            assertThat((String) rule.get("alert")).startsWith("Canarealm");
            assertThat((String) rule.get("expr")).isNotBlank();
            assertThat(String.valueOf(rule.get("for"))).matches("\\d+[smh]");
            assertThat(((Map<String, Object>) rule.get("labels")).get("severity")).isIn("page", "ticket");
            assertThat((String) ((Map<String, Object>) rule.get("annotations")).get("summary")).isNotBlank();
        }
        assertThat(rules).extracting(rule -> rule.get("alert")).doesNotHaveDuplicates();
    }

    @Test
    void theExpressionsUseOnlyMetricsCanarealmExports() throws IOException {
        for (Map<String, Object> rule : rules()) {
            Matcher metric = METRIC.matcher((String) rule.get("expr"));
            while (metric.find()) {
                assertThat(KNOWN).as(rule.get("alert").toString()).contains(metric.group());
            }
        }
    }
}
