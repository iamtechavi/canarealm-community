// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.settings;

import com.canarealm.app.alert.AlertChannels;
import com.canarealm.app.alert.AlertProperties;
import com.canarealm.app.check.ProblemProperties;
import com.canarealm.app.check.RiskRules;
import com.canarealm.app.check.SchedulerProperties;
import com.canarealm.app.check.WatchedRealms;
import com.canarealm.app.realms.RealmSettings;
import com.canarealm.app.realms.RealmState;
import com.canarealm.app.realms.RealmStates;
import com.canarealm.app.storage.JdbcUiQueries;
import com.canarealm.app.storage.UiRows.ProblemCounts;
import com.canarealm.app.storage.UiRows.RealmRow;
import com.canarealm.app.keycloak.KeycloakClock;
import com.canarealm.app.web.CanaryOverview;
import com.canarealm.app.web.Channels;
import com.canarealm.app.web.Formats;
import com.canarealm.app.web.Masking;
import com.canarealm.app.web.ProStatus;
import com.canarealm.app.web.ProStatusSource;
import com.canarealm.app.web.RulesOverview;
import com.canarealm.app.web.ScopedRealm;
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
import java.util.Set;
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
    private final WatchedRealms realms;
    private final JdbcUiQueries queries;

    public SettingsController(KeycloakTarget target, SchedulerProperties scheduler, ProblemProperties problems,
            AlertProperties alerts, AlertChannels channels, UiProperties ui, ProStatusSource pro,
            ObjectProvider<CanaryOverview> canary, ObjectProvider<RulesOverview> rules, RiskRules riskRules,
            ObjectProvider<AdminAccount> account, ObjectProvider<SignInMethod> signIn, Environment environment,
            Clock clock, ObjectProvider<UndoOverview> undo, ObjectProvider<KeycloakClock> keycloakClock,
            WatchedRealms realms, JdbcUiQueries queries) {
        this.realms = realms;
        this.queries = queries;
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

    public record RealmLine(String rowId, String name, String href, String watched, String access, String accessStyle,
            String accessLine, String lastCheck, String advice) {
    }

    public record KeptRealm(String name, String href, String text) {
    }

    public record RealmsView(String intro, List<RealmLine> lines, List<KeptRealm> history, String note) {
    }

    @GetMapping("/settings")
    String settings(Model model) {
        ProStatus status = proSource.current();
        RealmsView realmsView = realmsView(status);
        List<Section> sections = sections(status, realmsView != null);
        model.addAttribute("sections", sections);
        model.addAttribute("realms", realmsView);
        model.addAttribute("title", "Settings");
        return "settings";
    }

    private List<Section> sections(ProStatus pro, boolean realmsSection) {
        List<Section> sections = new ArrayList<>(List.of(keycloak(), checks(), storage(), alerts(pro), metrics(),
                canary(pro), rules(pro), accepted(), signIn(pro)));
        if (realmsSection) {
            sections.add(1, realmsSection());
        }
        UndoOverview overview = undo.getIfAvailable();
        if (pro.on(ProStatus.GUIDED_UNDO) && overview != null) {
            sections.add(undo(overview));
        }
        sections.add(license(pro));
        sections.add(version());
        return sections;
    }

    private Section keycloak() {
        List<Row> rows = new ArrayList<>(List.of(
                row("Server URL", target.url().toString(), "canarealm.keycloak.url"),
                row(realms.settings().several() ? "First realm" : "Realm", target.realm(), "canarealm.keycloak.realm"),
                row("Reader client id", target.reader().clientId(), "canarealm.keycloak.reader.client-id")));
        if (!target.readerInRealm()) {
            rows.add(row("Reader realm", target.readerRealm(), "canarealm.keycloak.reader.realm"));
        }
        rows.addAll(List.of(
                row("Reader secret", Masking.secret(target.reader().clientSecret()), "canarealm.keycloak.reader.client-secret"),
                row("Canary client id", target.canary().clientId(), "canarealm.keycloak.canary.client-id"),
                row("Canary secret", target.canary().hasSecret() ? Masking.HIDDEN : CANARY_SECRET_NOT_SET,
                        "canarealm.keycloak.canary.client-secret")));
        return new Section("keycloak", "Keycloak", rows);
    }

    private Section realmsSection() {
        RealmSettings settings = realms.settings();
        boolean refused = realms.refusal().isPresent();
        List<Row> rows = new ArrayList<>();
        rows.add(row("Watched now", String.join(", ", realms.watched()), ""));
        rows.add(row("More realms", settings.more().isEmpty() ? "None" : String.join(", ", settings.more())
                + (refused ? " (not watched: " + (proSource.current().installed() ? "Pro feature" : "not in this build")
                        + ")" : ""), "canarealm.keycloak.realms"));
        rows.add(badge("All realms", settings.allRealms() ? (refused ? "On, not used" : "On") : "Off",
                "canarealm.keycloak.all-realms", settings.allRealms() && !refused ? "ok" : "neutral"));
        if (settings.allRealms()) {
            rows.add(row("Excluded", settings.exclude().isEmpty() ? "None" : String.join(", ", settings.exclude()),
                    "canarealm.keycloak.exclude-realms"));
            rows.add(row("Realm limit", String.valueOf(settings.maxRealms()), "canarealm.keycloak.max-realms"));
        }
        rows.add(row("Checks at a time", String.valueOf(scheduler.parallelChecks()),
                "canarealm.scheduler.parallel-checks"));
        return new Section("realms", "Realms", rows);
    }

    private RealmsView realmsView(ProStatus pro) {
        List<RealmRow> stored = queries.realms(target.url());
        Set<String> watched = Set.copyOf(realms.watched());
        List<RealmRow> history = stored.stream().filter(row -> !watched.contains(row.name())).toList();
        if (!realms.settings().several() && history.isEmpty()) {
            return null;
        }
        List<RealmLine> lines = new ArrayList<>();
        int index = 0;
        for (WatchedRealms.Entry entry : realms.entries()) {
            index++;
            RealmState state = entry.state();
            String[] access = access(state, entry.watched());
            String last = state.lastCheck() == null ? "Not checked yet" : formats.time(state.lastCheck()) + ", "
                    + state.outcome();
            String advice = state.access() == RealmState.Access.NO_ACCESS ? "Realm " + entry.name() + ": "
                    + realms.states().advice(entry.name()) + ". The next check reads the realm; no restart is needed."
                    : null;
            lines.add(new RealmLine("realm-" + index, entry.name(), "/?realm=" + ScopedRealm.encode(entry.name()),
                    entry.watched() ? "Yes, " + entry.how().text() : "No: " + entry.notWatched(), access[0], access[1],
                    access[2], entry.watched() ? last : "", advice));
        }
        Map<Long, ProblemCounts> open = queries.openCountsByRealm();
        List<KeptRealm> kept = history.stream().map(row -> new KeptRealm(row.name(), "/problems?state=all&realm="
                + ScopedRealm.encode(row.name()), formats.plural(open.getOrDefault(row.id(), new ProblemCounts(0, 0))
                .total(), "open problem") + ", kept from earlier checks")).toList();
        String note = null;
        if (realms.refusal().isPresent() && realms.settings().several()) {
            note = pro.installed() ? "Canarealm Free watches one realm. Watching every realm of this Keycloak server is a"
                    + " Canarealm Pro feature (docs/realms.md)."
                    : "This build watches one realm. Watching every realm of a Keycloak server comes with the official"
                    + " Canarealm image and a Canarealm Pro license (docs/realms.md).";
        }
        if (note == null && realms.settings().allRealms() && realms.refusal().isEmpty() && !realms.findsUngranted()) {
            note = "A new realm that the reader holds no role of is not found, so it stays unwatched until someone gives"
                    + " the reader its roles. To have such realms reported as Cannot read, give the reader the role"
                    + " view-clients of client master-realm (setup-master-reader.sh --discover, see docs/realms.md).";
        }
        String id = target.reader().clientId();
        String fixed = target.readerFollowsRealm() ? null : target.readerRealm();
        String reader = watched.size() == 1 ? "The reader client " + id + " of realm " + (fixed == null
                ? realms.primary() : fixed) + " reads it."
                : fixed == null ? "The reader client " + id + " of each realm reads that realm."
                : "The reader client " + id + " of realm " + fixed + " reads them.";
        String intro = "Canarealm watches " + (watched.size() == 1 ? "realm " + realms.primary()
                : watched.size() + " realms") + " at " + target.url() + ". " + reader;
        return new RealmsView(intro, lines, kept, note);
    }

    private static String[] access(RealmState state, boolean watched) {
        if (!watched) {
            return new String[] {"Not watched", "outline", null};
        }
        List<String> hidden = state.notVisible().stream().filter(section -> !section.equals("groups")).toList();
        return switch (state.access()) {
            case READABLE -> hidden.isEmpty() ? new String[] {"Readable", "ok", null}
                    : new String[] {"Readable, some parts hidden", "warning", "Not visible to the reader: "
                            + String.join(", ", hidden) + "."};
            case NO_ACCESS -> new String[] {"Cannot read", "warning", "The reader is missing roles for this realm."};
            case NOT_FOUND -> new String[] {"Not found", "warning", "Keycloak answers 404 for this realm."};
            case UNKNOWN -> new String[] {"Unknown", "neutral", "The last check failed before reading: "
                    + (state.detail() == null ? "see the log" : state.detail())};
            case NOT_CHECKED -> new String[] {"Not checked yet", "neutral", null};
        };
    }

    private Section checks() {
        return new Section("checks", "Checks", List.of(
                row("Check interval", formats.every(target.checkInterval()) + " (" + target.checkInterval() + ")"
                        + (realms.multi() ? " for each realm" : ""),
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
        Channels.Channel email = Channels.find(list, "mail");
        rows.add(badge("E-mail", email.state(), "canarealm.alerts.mail.enabled", email.style()));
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
        Channels.Channel telegram = Channels.find(list, "telegram");
        rows.add(proBadge(pro, "Telegram", telegram.state(), "canarealm.alerts.telegram.enabled", telegram.style()));
        if (telegram.on()) {
            rows.add(row("Telegram chat", Masking.chatId(environment.getProperty("canarealm.alerts.telegram.chat-id")),
                    "canarealm.alerts.telegram.chat-id"));
            rows.add(row("Telegram bot token", Masking.secret(environment.getProperty("canarealm.alerts.telegram.bot-token")),
                    "canarealm.alerts.telegram.bot-token"));
        }
        Channels.Channel slack = Channels.find(list, "slack");
        rows.add(proBadge(pro, "Slack", slack.state(), "canarealm.alerts.slack.enabled", slack.style()));
        if (slack.on()) {
            rows.add(row("Slack webhook", Masking.host(environment.getProperty("canarealm.alerts.slack.webhook-url")),
                    "canarealm.alerts.slack.webhook-url"));
        }
        Channels.Channel teams = Channels.find(list, "teams");
        rows.add(proBadge(pro, "Microsoft Teams", teams.state(), "canarealm.alerts.teams.enabled", teams.style()));
        if (teams.on()) {
            rows.add(row("Teams webhook", Masking.host(environment.getProperty("canarealm.alerts.teams.webhook-url")),
                    "canarealm.alerts.teams.webhook-url"));
        }
        Channels.Channel pagerDuty = Channels.find(list, "pagerduty");
        rows.add(proBadge(pro, "PagerDuty", pagerDuty.state(), "canarealm.alerts.pagerduty.enabled", pagerDuty.style()));
        if (pagerDuty.on()) {
            rows.add(row("PagerDuty routing key", Masking.secret(environment.getProperty(
                    "canarealm.alerts.pagerduty.routing-key")), "canarealm.alerts.pagerduty.routing-key"));
            String events = environment.getProperty("canarealm.alerts.pagerduty.events-url", "").strip();
            rows.add(row("PagerDuty events URL", events.isEmpty() ? "PagerDuty's US service (default)" : events,
                    "canarealm.alerts.pagerduty.events-url"));
            String source = environment.getProperty("canarealm.alerts.pagerduty.source", "").strip();
            rows.add(row("PagerDuty source", source.isEmpty() ? "The Keycloak host (default)" : source,
                    "canarealm.alerts.pagerduty.source"));
        }
        rows.add(row("Sending", formats.every(alerts.sender().interval()) + ", up to " + alerts.sender().maxAttempts()
                + " attempts per alert", "canarealm.alerts.sender.interval"));
        if (pro.installed()) {
            String publicUrl = environment.getProperty("canarealm.public-url", "").strip();
            rows.add(row("Public URL", publicUrl.isEmpty() ? "Not set: chat messages and Teams cards have no \"Open"
                    + " problem\" button, and PagerDuty incidents have no link" : publicUrl, "canarealm.public-url"));
        }
        return new Section("alerts", "Alerts", rows);
    }

    private Section metrics() {
        List<Row> rows = new ArrayList<>();
        boolean on = environment.getProperty("canarealm.metrics.enabled", Boolean.class, false);
        rows.add(badge("Prometheus endpoint", on ? "On" : "Off", "canarealm.metrics.enabled", on ? "ok" : "neutral"));
        if (on) {
            String base = environment.getProperty("management.endpoints.web.base-path", "/actuator");
            rows.add(row("Address", base + "/prometheus on port " + environment.getProperty("server.port", "8080")
                    + ", bearer token required", "canarealm.metrics.enabled"));
            rows.add(row("Token", Masking.secret(environment.getProperty("canarealm.metrics.token")),
                    "canarealm.metrics.token"));
        }
        return new Section("metrics", "Metrics", rows);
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
        rows.add(row("Writer realm", overview.writerRealm() + (overview.writerRealmDefault() ? realms.multi()
                ? " (the first realm)" : " (the watched realm)" : ""), "canarealm.undo.writer.realm"));
        rows.add(row("Writer secret", overview.secretSet() ? Masking.HIDDEN : Masking.NOT_SET + " (only needed for the Pro"
                + " undo)", "canarealm.undo.writer.client-secret"));
        rows.add(row("Writes to", writesTo(overview), ""));
        return new Section("undo", "Undo", rows);
    }

    private String writesTo(UndoOverview overview) {
        if (!overview.on() || !realms.multi()) {
            return overview.writesTo();
        }
        if (RealmStates.MASTER.equals(overview.writerRealm())) {
            return "the realm of the change you undo, in any realm whose <realm>-realm roles the writer holds, at "
                    + target.url() + "; only after a confirmed undo";
        }
        return "realm " + overview.writerRealm() + " only, at " + target.url() + ", only after a confirmed undo;"
                + " changes of other realms cannot be undone";
    }

    private Section accepted() {
        String ids = problems.accepted().isEmpty() ? "None"
                : problems.accepted().stream().map(id -> realms.multi() ? queries.realmOfProblem(id)
                        .map(row -> id + " (realm " + row.name() + ")").orElse(String.valueOf(id)) : String.valueOf(id))
                        .collect(Collectors.joining(", "));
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
