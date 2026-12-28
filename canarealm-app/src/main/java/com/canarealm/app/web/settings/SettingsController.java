// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.settings;

import com.canarealm.app.alert.AlertChannels;
import com.canarealm.app.alert.AlertProperties;
import com.canarealm.app.check.ProblemProperties;
import com.canarealm.app.check.RiskRules;
import com.canarealm.app.check.SchedulerProperties;
import com.canarealm.app.keycloak.KeycloakClock;
import com.canarealm.app.web.CanaryOverview;
import com.canarealm.app.web.Channels;
import com.canarealm.app.web.Formats;
import com.canarealm.app.web.Masking;
import com.canarealm.app.web.ProStatus;
import com.canarealm.app.web.ProStatusSource;
import com.canarealm.app.web.RulesOverview;
import com.canarealm.app.web.UiProperties;
import com.canarealm.app.web.UndoOverview;
import com.canarealm.app.web.security.AdminAccount;
import com.canarealm.app.web.security.SignInMethod;
import com.canarealm.core.CanarealmVersion;
import com.canarealm.core.config.KeycloakTarget;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class SettingsController {

    private final KeycloakTarget target;
    private final SchedulerProperties scheduler;
    private final ProblemProperties problems;
    private final AlertProperties alerts;
    private final AlertChannels channels;
    private final UiProperties ui;
    private final ProStatusSource proSource;
    private final ObjectProvider<KeycloakClock> keycloakClock;
    private final ObjectProvider<CanaryOverview> canary;
    private final ObjectProvider<RulesOverview> rules;
    private final ObjectProvider<UndoOverview> undo;
    private final RiskRules riskRules;
    private final ObjectProvider<AdminAccount> account;
    private final ObjectProvider<SignInMethod> signIn;
    private final Environment environment;
    private final Formats formats;

    public SettingsController(KeycloakTarget target, SchedulerProperties scheduler, ProblemProperties problems,
            AlertProperties alerts, AlertChannels channels, UiProperties ui, ProStatusSource pro,
            ObjectProvider<CanaryOverview> canary, ObjectProvider<RulesOverview> rules, RiskRules riskRules,
            ObjectProvider<AdminAccount> account, ObjectProvider<SignInMethod> signIn, Environment environment,
            Clock clock, ObjectProvider<UndoOverview> undo, ObjectProvider<KeycloakClock> keycloakClock) {
        this.undo = undo;
        this.keycloakClock = keycloakClock;
        this.target = target;
        this.scheduler = scheduler;
        this.problems = problems;
        this.alerts = alerts;
        this.channels = channels;
        this.ui = ui;
        this.proSource = pro;
        this.canary = canary;
        this.rules = rules;
        this.riskRules = riskRules;
        this.account = account;
        this.signIn = signIn;
        this.environment = environment;
        this.formats = new Formats(clock);
    }

    public static final List<Map.Entry<String, String>> FREE_RULES = List.of(
            Map.entry("scope-mapping", "Roles added to client scope mappings"),
            Map.entry("default-scope-removed", "Default client scopes removed"),
            Map.entry("protocol-mapper", "Protocol mappers deleted or changed"));

    static final Duration CLOCK_NOTE = Duration.ofMinutes(1);

    static final String CANARY_SECRET_NOT_SET = "Not set (only needed for the Pro token canary)";

    private static final String PRO_RULES_SUMMARY = "wildcard redirect URIs, direct grants and the implicit flow, clients"
            + " made public, brute-force detection, token and session lifetimes, admin roles, password policy and OTP,"
            + " Require SSL, identity providers";

    public record Row(String setting, String value, String property, String variable, String badge) {
    }

    public record Section(String id, String title, List<Row> rows) {
    }

    @GetMapping("/settings")
    String settings(Model model) {
        ProStatus status = proSource.current();
        List<Section> sections = sections(status);
        model.addAttribute("sections", sections);
        model.addAttribute("title", "Settings");
        return "settings";
    }

    private List<Section> sections(ProStatus pro) {
        List<Section> sections = new ArrayList<>(List.of(keycloak(), checks(), storage(), alerts(pro), canary(pro),
                rules(pro), accepted(), signIn(pro)));
        UndoOverview overview = undo.getIfAvailable();
        if (pro.on(ProStatus.GUIDED_UNDO) && overview != null) {
            sections.add(undo(overview));
        }
        sections.add(license(pro));
        sections.add(version());
        return sections;
    }

    private Section keycloak() {
        return new Section("keycloak", "Keycloak", List.of(
                row("Server URL", target.url().toString(), "canarealm.keycloak.url"),
                row("Realm", target.realm(), "canarealm.keycloak.realm"),
                row("Reader client id", target.reader().clientId(), "canarealm.keycloak.reader.client-id"),
                row("Reader secret", Masking.secret(target.reader().clientSecret()), "canarealm.keycloak.reader.client-secret"),
                row("Canary client id", target.canary().clientId(), "canarealm.keycloak.canary.client-id"),
                row("Canary secret", target.canary().hasSecret() ? Masking.HIDDEN : CANARY_SECRET_NOT_SET,
                        "canarealm.keycloak.canary.client-secret")));
    }

    private Section checks() {
        return new Section("checks", "Checks", List.of(
                row("Check interval", formats.every(target.checkInterval()) + " (" + target.checkInterval() + ")",
                        "canarealm.keycloak.check-interval"),
                row("First check after startup", formats.exact(scheduler.initialDelay()) + " (" + scheduler.initialDelay()
                        + ")", "canarealm.scheduler.initial-delay"),
                badge("Scheduler", scheduler.enabled() ? "On" : "Off", "canarealm.scheduler.enabled",
                        scheduler.enabled() ? "ok" : "neutral")));
    }

    private Section storage() {
        Masking.Storage storage = Masking.storage(environment.getProperty("spring.datasource.url"),
                environment.getProperty("canarealm.data-dir"));
        return new Section("storage", "Storage", List.of(
                row("Type", storage.type(), "spring.datasource.url"),
                row("Location", storage.location(), storage.type().startsWith("H2 file") ? "canarealm.data-dir"
                        : "spring.datasource.url")));
    }

    private Section alerts(ProStatus pro) {
        List<Row> rows = new ArrayList<>();
        List<Channels.Channel> list = Channels.of(channels, pro);
        AlertProperties.Mail mail = alerts.mail();
        rows.add(badge("E-mail", list.get(0).state(), "canarealm.alerts.mail.enabled", list.get(0).style()));
        if (mail.enabled()) {
            rows.add(row("From", Masking.email(mail.from()), "canarealm.alerts.mail.from"));
            rows.add(row("Recipients", mail.to().size() + ": " + mail.to().stream().map(Masking::email)
                    .collect(Collectors.joining(", ")), "canarealm.alerts.mail.to"));
            String host = environment.getProperty("spring.mail.host", "");
            String port = environment.getProperty("spring.mail.port", "25");
            rows.add(row("SMTP server", host.isBlank() ? Masking.NOT_SET : host + ":" + port, "spring.mail.host"));
            rows.add(row("SMTP login", environment.getProperty("spring.mail.username", "").isBlank() ? "None"
                    : Masking.HIDDEN, "spring.mail.username"));
        }
        rows.add(proBadge(pro, "Telegram", list.get(1).state(), "canarealm.alerts.telegram.enabled", list.get(1).style()));
        if (list.get(1).on()) {
            rows.add(row("Telegram chat", Masking.chatId(environment.getProperty("canarealm.alerts.telegram.chat-id")),
                    "canarealm.alerts.telegram.chat-id"));
            rows.add(row("Telegram bot token", Masking.secret(environment.getProperty("canarealm.alerts.telegram.bot-token")),
                    "canarealm.alerts.telegram.bot-token"));
        }
        rows.add(proBadge(pro, "Slack", list.get(2).state(), "canarealm.alerts.slack.enabled", list.get(2).style()));
        if (list.get(2).on()) {
            rows.add(row("Slack webhook", Masking.host(environment.getProperty("canarealm.alerts.slack.webhook-url")),
                    "canarealm.alerts.slack.webhook-url"));
        }
        rows.add(row("Sending", formats.every(alerts.sender().interval()) + ", up to " + alerts.sender().maxAttempts()
                + " attempts per alert", "canarealm.alerts.sender.interval"));
        if (pro.installed()) {
            String publicUrl = environment.getProperty("canarealm.public-url", "").strip();
            rows.add(row("Public URL", publicUrl.isEmpty() ? "Not set: Telegram and Slack messages have no \"Open"
                    + " problem\" button" : publicUrl, "canarealm.public-url"));
        }
        return new Section("alerts", "Alerts", rows);
    }

    private Section canary(ProStatus pro) {
        List<Row> rows = new ArrayList<>();
        CanaryOverview overview = canary.getIfAvailable();
        if (!pro.on(ProStatus.TOKEN_CANARY) || overview == null) {
            rows.add(proBadge(pro, "Token canary", pro.offBadge(), "canarealm.canary.enabled", "outline"));
        } else {
            rows.add(badge("Token canary", overview.enabled() ? "On" : "Off", "canarealm.canary.enabled",
                    overview.enabled() ? "ok" : "neutral"));
            rows.add(row("Canary client id", overview.clientId(), "canarealm.keycloak.canary.client-id"));
            rows.add(row("Interval", formats.every(overview.interval()) + " (" + overview.interval() + ")",
                    "canarealm.canary.interval"));
            rows.add(row("Errors before a warning", String.valueOf(overview.errorsBeforeWarning()),
                    "canarealm.canary.errors-before-warning"));
            rows.add(row("Expectations", String.join("; ", overview.expectations()), "canarealm.canary.expect"));
        }
        return new Section("canary", "Token canary", rows);
    }

    private Section rules(ProStatus pro) {
        List<Row> rows = new ArrayList<>();
        for (Map.Entry<String, String> rule : FREE_RULES) {
            boolean on = riskRules.loaded(rule.getKey());
            rows.add(new Row(rule.getValue() + " (" + rule.getKey() + ")", on ? "On" : "Off", "", "", on ? "ok" : "neutral"));
        }
        RulesOverview overview = rules.getIfAvailable();
        if (!pro.on(ProStatus.PRO_RULES) || overview == null) {
            rows.add(new Row("Pro risk rules (" + ProStatus.PRO_RULES + "): " + PRO_RULES_SUMMARY, pro.offBadge(), "", "",
                    "outline"));
        } else {
            for (RulesOverview.Entry rule : overview.rules()) {
                boolean on = riskRules.loaded(rule.id());
                rows.add(new Row(rule.name() + " (" + rule.id() + ")", on ? "On" : "Off", "", "", on ? "ok" : "neutral"));
            }
            for (RulesOverview.Limit limit : overview.limits()) {
                rows.add(row(limit.name() + " limit", formats.exact(limit.value()) + " (" + limit.value() + ")",
                        limit.property()));
            }
        }
        return new Section("rules", "Risk rules", rows);
    }

    private Section undo(UndoOverview overview) {
        List<Row> rows = new ArrayList<>();
        rows.add(badge("Undo", overview.state(), "canarealm.undo.enabled", overview.on() ? "ok" : "neutral"));
        rows.add(row("Writer client", overview.writerClientId().isEmpty() ? Masking.NOT_SET : overview.writerClientId(),
                "canarealm.undo.writer.client-id"));
        rows.add(row("Writer realm", overview.writerRealm() + (overview.writerRealmDefault() ? " (the watched realm)" : ""),
                "canarealm.undo.writer.realm"));
        rows.add(row("Writer secret", overview.secretSet() ? Masking.HIDDEN : Masking.NOT_SET + " (only needed for the Pro"
                + " undo)", "canarealm.undo.writer.client-secret"));
        rows.add(row("Writes to", overview.writesTo(), ""));
        return new Section("undo", "Undo", rows);
    }

    private Section accepted() {
        String ids = problems.accepted().isEmpty() ? "None"
                : problems.accepted().stream().map(String::valueOf).collect(Collectors.joining(", "));
        return new Section("accepted", "Accepted by setting", List.of(row("Accepted problems", ids,
                "canarealm.problems.accepted")));
    }

    private Section signIn(ProStatus pro) {
        List<Row> rows = new ArrayList<>();
        AdminAccount admin = account.getIfAvailable();
        rows.add(row("Administrator username", ui.admin().username(), "canarealm.ui.admin.username"));
        String password;
        String style = null;
        if (admin == null) {
            password = "Not used here";
        } else {
            switch (admin.source()) {
                case BCRYPT -> password = "Set in the configuration (bcrypt)";
                case NOOP -> {
                    password = "Set in the configuration, not encoded ({noop}). Use a bcrypt value";
                    style = "warning";
                }
                default -> password = "Generated at startup; written once to the log; it changes at every restart";
            }
        }
        rows.add(new Row("Administrator password", password, "canarealm.ui.admin.password", variable(
                "canarealm.ui.admin.password"), style));
        rows.add(row("Lockout", ui.login().maxFailures() + " failed sign-ins lock the password sign-in for "
                + formats.exact(ui.login().lockout()) + ", longer after repeated lockouts (at most "
                + formats.exact(ui.login().maxLockout()) + ")", "canarealm.ui.login.max-failures"));
        rows.add(row("Longest session", formats.exact(ui.session().maxLifetime()), "canarealm.ui.session.max-lifetime"));
        boolean on = signIn.orderedStream().findAny().isPresent();
        if (!pro.on(ProStatus.SSO_AND_ROLES)) {
            rows.add(proBadge(pro, "Keycloak sign-in", pro.offBadge(), "canarealm.ui.oidc.enabled", "outline"));
        } else {
            rows.add(badge("Keycloak sign-in", on ? "On" : "Off", "canarealm.ui.oidc.enabled", on ? "ok" : "neutral"));
        }
        if (pro.installed() && ui.oidc().enabled()) {
            rows.add(row("Issuer", ui.oidc().issuerUri().isEmpty() ? Masking.NOT_SET : ui.oidc().issuerUri(),
                    "canarealm.ui.oidc.issuer-uri"));
            rows.add(row("Client id", ui.oidc().clientId(), "canarealm.ui.oidc.client-id"));
            rows.add(row("Client secret", Masking.secret(ui.oidc().clientSecret()), "canarealm.ui.oidc.client-secret"));
            rows.add(row("Required role", ui.oidc().requiredRoleClient().isEmpty()
                    ? ui.oidc().requiredRole() + " (realm role)"
                    : ui.oidc().requiredRole() + " (client role of client '" + ui.oidc().requiredRoleClient() + "')",
                    "canarealm.ui.oidc.required-role"));
        }
        return new Section("sign-in", "Sign-in", rows);
    }

    private Section license(ProStatus pro) {
        List<Row> rows = new ArrayList<>();
        String style = pro.notice().present() && !"info".equals(pro.notice().level()) ? pro.notice().level() : null;
        rows.add(pro.installed() ? new Row("Status", pro.license(), "canarealm.license.key",
                variable("canarealm.license.key"), style) : new Row("Status", pro.license(), "", "", style));
        for (ProStatus.Detail detail : pro.details()) {
            rows.add(new Row(detail.name(), detail.value(), "", "", detail.style()));
        }
        for (ProStatus.Feature feature : pro.features()) {
            rows.add(new Row(capitalized(feature.name()) + " (" + feature.key() + ")", feature.on() ? "On" : "Off", "",
                    "", feature.on() ? "ok" : "neutral"));
        }
        return new Section("license", "License", rows);
    }

    private Section version() {
        String commit = environment.getProperty("git.commit.id.abbrev", "");
        String time = environment.getProperty("git.commit.time", "");
        List<Row> rows = new ArrayList<>(List.of(
                row("Canarealm", CanarealmVersion.version(), ""),
                row("Commit", commit.isEmpty() ? "unknown" : commit + (time.isEmpty() ? "" : " (" + time + ")"), ""),
                row("Java", Runtime.version().toString(), "")));
        KeycloakClock clock = keycloakClock.getIfAvailable();
        Optional<Duration> offset = clock == null ? Optional.empty() : clock.offset();
        if (offset.isPresent() && offset.get().abs().compareTo(CLOCK_NOTE) > 0) {
            rows.add(new Row("Keycloak clock", formats.exact(rounded(offset.get().abs())) + (offset.get().isNegative()
                    ? " behind" : " ahead of") + " this computer, seen in the issue time of Keycloak's tokens", "", "",
                    "warning"));
        }
        return new Section("version", "Version", rows);
    }

    static Duration rounded(Duration duration) {
        if (duration.toDays() >= 2) {
            return Duration.ofDays(duration.toDays());
        }
        if (duration.toHours() >= 2) {
            return Duration.ofHours(duration.toHours());
        }
        return Duration.ofMinutes(Math.max(1, duration.toMinutes()));
    }

    private static Row row(String setting, String value, String property) {
        return new Row(setting, value, property, variable(property), null);
    }

    private static Row badge(String setting, String value, String property, String style) {
        return new Row(setting, value, property, variable(property), style);
    }

    private static Row proBadge(ProStatus pro, String setting, String value, String property, String style) {
        return pro.installed() ? badge(setting, value, property, style) : new Row(setting, value, "", "", style);
    }

    static String variable(String property) {
        if (property == null || property.isEmpty()) {
            return "";
        }
        return property.toUpperCase(Locale.ROOT).replace(".", "_").replace("-", "");
    }

    private static String capitalized(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
