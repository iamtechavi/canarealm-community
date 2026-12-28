// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.dashboard;

import com.canarealm.app.alert.AlertChannels;
import com.canarealm.app.check.SchedulerProperties;
import com.canarealm.app.storage.JdbcUiQueries;
import com.canarealm.app.storage.UiRows.CanaryRun;
import com.canarealm.app.storage.UiRows.ChangeSummary;
import com.canarealm.app.storage.UiRows.ChangesToday;
import com.canarealm.app.storage.UiRows.ChannelStats;
import com.canarealm.app.storage.UiRows.CheckRun;
import com.canarealm.app.storage.UiRows.Problem;
import com.canarealm.app.storage.UiRows.ProblemCounts;
import com.canarealm.app.storage.UiRows.SnapshotCounts;
import com.canarealm.app.web.CanaryOverview;
import com.canarealm.app.web.CanaryTexts;
import com.canarealm.app.web.Channels;
import com.canarealm.app.web.Formats;
import com.canarealm.app.web.ProStatus;
import com.canarealm.app.web.ProStatusSource;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.snapshot.CanonicalJson;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class DashboardController {

    static final int OPEN_SHOWN = 10;
    static final int LATEST_CHANGES = 5;

    private final JdbcUiQueries queries;
    private final KeycloakTarget target;
    private final ProStatusSource pro;
    private final ObjectProvider<CanaryOverview> canary;
    private final AlertChannels channels;
    private final SchedulerProperties scheduler;
    private final Formats formats;

    public DashboardController(JdbcUiQueries queries, KeycloakTarget target, ProStatusSource pro,
            ObjectProvider<CanaryOverview> canary, AlertChannels channels, SchedulerProperties scheduler, Clock clock) {
        this.queries = queries;
        this.target = target;
        this.pro = pro;
        this.canary = canary;
        this.channels = channels;
        this.scheduler = scheduler;
        this.formats = new Formats(clock);
    }

    public record Banner(String style, String title, List<String> lines) {
    }

    public record Card(String badge, String style, String value, List<String> lines) {
    }

    public record View(Banner banner, CheckRun lastCheck, Card check, ProblemCounts counts, ChangesToday today, Card canary,
            Card channels, List<Channels.Channel> channelList, List<Problem> openProblems, int moreOpen,
            List<ChangeSummary> latest, String state, Instant updatedAt, boolean auto) {

        public String title() {
            return counts.danger() > 0 ? "(" + counts.danger() + " DANGER) Dashboard" : "Dashboard";
        }

        public String bannerKey() {
            return CanonicalJson.sha256Hex(banner.style() + "|" + banner.title()).substring(0, 12);
        }
    }

    @GetMapping("/")
    String dashboard(@RequestParam(name = "auto", required = false) String auto, Model model) {
        View view = view(!"off".equals(auto));
        model.addAttribute("view", view);
        model.addAttribute("title", view.title());
        return "dashboard";
    }

    @GetMapping("/dashboard/cards")
    String cards(@RequestParam(name = "v", required = false) String state,
            @RequestParam(name = "b", required = false) String banner, Model model, HttpServletResponse response) {
        View view = view(true);
        model.addAttribute("view", view);
        if (view.state().equals(state)) {
            response.setHeader("HX-Reswap", "none");
            return "dashboard-update :: unchanged";
        }
        model.addAttribute("announce", !view.bannerKey().equals(banner));
        return "dashboard-update :: update";
    }

    View view(boolean auto) {
        Instant now = formats.now();
        Optional<Long> realm = queries.realmId(target.url(), target.realm());
        CheckRun last = realm.flatMap(queries::lastCheck).orElse(null);
        CheckRun finished = last != null && last.running() ? realm.flatMap(queries::lastFinishedCheck).orElse(null) : last;
        int failedInARow = realm.map(queries::failedChecksInARow).orElse(0);
        SnapshotCounts snapshots = realm.map(queries::snapshotCounts).orElse(new SnapshotCounts(0, null, 0));
        ProblemCounts counts = realm.map(queries::openCounts).orElse(new ProblemCounts(0, 0));
        ChangesToday today = realm.map(id -> queries.changesSince(id, formats.startOfToday()))
                .orElse(new ChangesToday(0, null));
        List<Problem> open = realm.map(id -> queries.openProblems(id, OPEN_SHOWN + 1)).orElse(List.of());
        List<ChangeSummary> latest = realm.map(id -> queries.changes(id, 0, LATEST_CHANGES).changes()).orElse(List.of());
        List<ChannelStats> stats = realm.map(id -> queries.channelStats(id, now.minus(Duration.ofHours(24))))
                .orElse(List.of());
        CanaryOverview overview = canary.getIfAvailable();
        CanaryRun lastRun = overview == null ? null
                : realm.flatMap(id -> queries.canaryRuns(id, overview.clientId(), 1).stream().findFirst()).orElse(null);
        List<Channels.Channel> channelList = Channels.of(channels, pro.current());
        Card check = checkCard(last, snapshots);
        Card canaryCard = canaryCard(overview, lastRun);
        Card channelCard = channelCard(channelList, stats);
        Banner banner = banner(counts, last, finished, failedInARow, snapshots, lastRun);
        int moreOpen = Math.max(0, counts.total() - Math.min(open.size(), OPEN_SHOWN));
        String state = CanonicalJson.sha256Hex(String.join("|", String.valueOf(last), String.valueOf(counts),
                String.valueOf(today), String.valueOf(open.stream().map(Problem::id).toList()),
                String.valueOf(latest.stream().map(change -> change.id() + ":" + change.opened().size() + ":"
                        + change.fixed().size()).toList()), String.valueOf(lastRun == null ? null : lastRun.id()),
                String.valueOf(stats), String.valueOf(channelList), String.valueOf(snapshots))).substring(0, 16);
        return new View(banner, last, check, counts, today, canaryCard, channelCard, channelList,
                open.stream().limit(OPEN_SHOWN).toList(), moreOpen, latest, state, now, auto);
    }

    private Card checkCard(CheckRun last, SnapshotCounts snapshots) {
        if (last == null) {
            return new Card("Not run yet", "neutral", null, List.of("The first check runs " + formats.exact(
                    scheduler.initialDelay()) + " after startup."));
        }
        List<String> lines = new ArrayList<>();
        String badge;
        String style;
        if (last.running()) {
            badge = "Running";
            style = "info";
        } else {
            switch (last.outcome()) {
                case "changed" -> {
                    badge = snapshots.snapshots() <= 1 ? "Baseline saved" : "Changed";
                    style = "info";
                }
                case "unchanged" -> {
                    badge = "No change";
                    style = "ok";
                }
                default -> {
                    badge = "Check failed";
                    style = "warning";
                }
            }
        }
        if (last.snapshotId() != null) {
            lines.add("Snapshot " + last.snapshotId() + " (hash\u00a0" + formats.hash(last.hash()) + ")");
        }
        if ("failed".equals(last.outcome())) {
            lines.add(formats.cut(formats.firstLine(last.errorMessage())));
        }
        if (!scheduler.enabled()) {
            lines.add("Automatic checks are off");
        } else {
            Instant next = last.startedAt().plus(target.checkInterval());
            lines.add(next.isAfter(formats.now()) ? "Next check due at about " + formats.shortClock(next) + "\u00a0UTC"
                    : "Next check is due now");
        }
        return new Card(badge, style, null, lines);
    }

    private Card canaryCard(CanaryOverview overview, CanaryRun run) {
        ProStatus status = pro.current();
        if (!status.on(ProStatus.TOKEN_CANARY)) {
            return new Card(status.offBadge(), "outline", null, List.of(status.offReason()));
        }
        if (overview == null || !overview.enabled()) {
            return new Card("Off", "neutral", null, List.of(overview == null ? "The token canary is not set up."
                    : "Turned off by the setting " + overview.offSwitch() + "."));
        }
        if (run == null) {
            return new Card("Not run yet", "neutral", null, List.of("The first run starts about "
                    + formats.exact(overview.initialDelay()) + " after startup."));
        }
        List<String> lines = new ArrayList<>();
        lines.add(formats.ago(run.startedAt()) + ", " + CanaryTexts.trigger(run.trigger()).toLowerCase());
        switch (run.outcome()) {
            case "passed" -> {
                if (run.lifetimeSeconds() != null) {
                    lines.add("Token lifetime " + formats.plural(run.lifetimeSeconds(), "second"));
                }
            }
            case "failed" -> lines.add(formats.plural(run.failures().size(), "expectation") + " not met");
            default -> lines.add(CanaryTexts.error(run.errorKind()));
        }
        return new Card(CanaryTexts.outcome(run.outcome()), CanaryTexts.style(run.outcome()), null, lines);
    }

    private Card channelCard(List<Channels.Channel> list, List<ChannelStats> stats) {
        int sent = stats.stream().mapToInt(ChannelStats::sent).sum();
        int pending = stats.stream().mapToInt(ChannelStats::pending).sum();
        int failed = stats.stream().mapToInt(ChannelStats::failed).sum();
        String totals = "Last 24 hours: " + sent + " sent, " + pending + " waiting, " + failed + " not delivered";
        if (failed > 0) {
            return new Card(formats.plural(failed, "alert") + " not delivered", "danger", null, List.of(totals));
        }
        if (list.stream().noneMatch(Channels.Channel::on)) {
            return new Card("No channel is on", "warning", null, List.of("Problems are stored, but no alert is sent."));
        }
        return new Card("On", "ok", null, List.of(totals));
    }

    private Banner banner(ProblemCounts counts, CheckRun last, CheckRun finished, int failedInARow,
            SnapshotCounts snapshots, CanaryRun lastRun) {
        String failing = failedInARow > 0 && finished != null && "failed".equals(finished.outcome())
                ? (failedInARow == 1 ? "The last check failed." : "The last " + failedInARow + " checks failed.")
                        + " Last error: " + formats.cut(formats.firstLine(finished.errorMessage())) : null;
        if (counts.danger() > 0) {
            List<String> lines = new ArrayList<>();
            String line = "Open each problem to see what changed and how to fix it.";
            if (lastRun != null && "failed".equals(lastRun.outcome())) {
                line += " The token canary failed " + formats.ago(lastRun.startedAt()) + ": tokens break "
                        + formats.plural(lastRun.failures().size(), "expectation") + ".";
            }
            lines.add(line);
            if (failing != null) {
                lines.add(failing);
            }
            return new Banner("danger", "Action needed: " + formats.plural(counts.danger(), "DANGER problem")
                    + (counts.danger() == 1 ? " is open." : " are open."), lines);
        }
        if (failing != null) {
            return new Banner("warning", "Canarealm cannot check the realm right now.", List.of(failing));
        }
        if (counts.warning() > 0) {
            return new Banner("warning", formats.plural(counts.warning(), "WARNING problem")
                    + (counts.warning() == 1 ? " is open." : " are open."),
                    List.of("Nothing is broken for certain, but look at it soon."));
        }
        if (last == null || snapshots.snapshots() == 0) {
            return new Banner("neutral", "Waiting for the first check.", List.of("Canarealm reads the realm about "
                    + formats.exact(scheduler.initialDelay()) + " after startup, then " + formats.every(target.checkInterval())
                    + "."));
        }
        if (snapshots.changes() == 0) {
            return new Banner("ok", "All clear. The first snapshot is saved.",
                    List.of("This is the baseline. Changes from now on are compared with it."));
        }
        if (last.running() || finished == null) {
            return new Banner("ok", "All clear: no open problems.", List.of("A check is running now."));
        }
        String found = "changed".equals(finished.outcome()) ? "found a change" : "found no change";
        return new Banner("ok", "All clear: no open problems.", List.of("The last check, at "
                + formats.clock(finished.startedAt()) + ", " + found + "."));
    }
}
