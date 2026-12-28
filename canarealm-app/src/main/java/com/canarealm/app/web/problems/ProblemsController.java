// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.problems;

import com.canarealm.app.alert.AlertProperties;
import com.canarealm.app.check.RiskRules;
import com.canarealm.app.storage.JdbcAnalysisStore;
import com.canarealm.app.storage.JdbcUiQueries;
import com.canarealm.app.storage.JdbcUndoStore;
import com.canarealm.app.storage.JdbcUiQueries.ProblemFilter;
import com.canarealm.app.storage.UiRows.Problem;
import com.canarealm.app.storage.UiRows.ProblemDetail;
import com.canarealm.app.storage.UiRows.ProblemFilterCounts;
import com.canarealm.app.storage.UiRows.ProblemPage;
import com.canarealm.app.web.Formats;
import com.canarealm.app.web.PageActions;
import com.canarealm.app.web.Pages;
import com.canarealm.app.web.ProStatus;
import com.canarealm.app.web.ProStatusSource;
import com.canarealm.app.web.security.SignedInUser;
import com.canarealm.app.web.settings.SettingsController;
import com.canarealm.app.web.undo.UndoController;
import com.canarealm.core.config.KeycloakTarget;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class ProblemsController {

    public static final int MIN_REASON = 3;
    public static final int MAX_REASON = 500;
    static final int MAX_RUNS = 20;

    private static final Logger log = LoggerFactory.getLogger(ProblemsController.class);

    private final JdbcUiQueries queries;
    private final JdbcAnalysisStore analysis;
    private final KeycloakTarget target;
    private final AlertProperties alerts;
    private final RiskRules rules;
    private final ProStatusSource pro;
    private final Formats formats;
    private final JdbcUndoStore undo;
    private final ObjectProvider<PageActions> actions;

    public ProblemsController(JdbcUiQueries queries, JdbcAnalysisStore analysis, KeycloakTarget target,
            AlertProperties alerts, RiskRules rules, ProStatusSource pro, Clock clock, JdbcUndoStore undo,
            ObjectProvider<PageActions> actions) {
        this.undo = undo;
        this.actions = actions;
        this.queries = queries;
        this.analysis = analysis;
        this.target = target;
        this.alerts = alerts;
        this.rules = rules;
        this.pro = pro;
        this.formats = new Formats(clock);
    }

    public record Filter(String key, String label, int count, boolean current) {
    }

    public record HistoryLine(String time, String iso, String text) {
    }

    @GetMapping("/problems")
    String problems(@RequestParam(name = "state", required = false) String state,
            @RequestParam(name = "page", required = false) Integer page, Model model) {
        ProblemFilter filter = filter(state);
        int current = Pages.page(page);
        Optional<Long> realm = realmId();
        ProblemFilterCounts counts = realm.map(queries::problemCounts).orElse(new ProblemFilterCounts(0, 0, 0));
        ProblemPage problems = realm.map(id -> queries.problems(id, filter, (current - 1) * Pages.PAGE_SIZE,
                Pages.PAGE_SIZE)).orElse(new ProblemPage(List.of(), 0));
        String key = filter.name().toLowerCase(Locale.ROOT);
        model.addAttribute("filters", List.of(
                new Filter("open", "Open", counts.open(), filter == ProblemFilter.OPEN),
                new Filter("resolved", "Fixed or replaced", counts.resolved(), filter == ProblemFilter.RESOLVED),
                new Filter("accepted", "Accepted", counts.accepted(), filter == ProblemFilter.ACCEPTED),
                new Filter("all", "All", counts.all(), filter == ProblemFilter.ALL)));
        model.addAttribute("filter", key);
        model.addAttribute("problems", problems);
        model.addAttribute("pager", new Pages.Pager("/problems", "state=" + key, current, problems.total(),
                Pages.PAGE_SIZE));
        model.addAttribute("title", "Problems");
        return "problems/list";
    }

    @GetMapping("/problems/{id}")
    String problem(@PathVariable("id") long id, Model model, HttpServletResponse response) {
        Optional<ProblemDetail> detail = realmId().flatMap(realm -> queries.problemDetail(realm, id, MAX_RUNS));
        if (detail.isEmpty()) {
            return Pages.notFound(response, model, "There is no problem " + id + " in this Canarealm. A chat button may"
                    + " point at another installation.");
        }
        model.addAttribute("detail", detail.get());
        Problem shown = detail.get().problem();
        ProStatus status = pro.current();
        boolean paused = status.installed() && !status.on(ProStatus.PRO_RULES)
                && SettingsController.FREE_RULES.stream().noneMatch(rule -> rule.getKey().equals(shown.ruleId()));
        model.addAttribute("ruleOff", shown.open() && !shown.canary() && (paused || !rules.loaded(shown.ruleId())));
        model.addAttribute("ruleOffReason", status.installed() ? "the Pro risk rules need an active Canarealm Pro license"
                : "the Pro risk rules are not part of this build");
        model.addAttribute("history", history(detail.get()));
        PageActions pageActions = actions.getIfAvailable();
        model.addAttribute("action", pageActions == null || !shown.open() ? null
                : pageActions.forProblem(id).orElse(null));
        model.addAttribute("undoRuns", pageActions == null ? List.of() : realmId()
                .map(realm -> undo.runsForProblem(realm, id)).orElse(List.of()).stream().map(UndoController::row).toList());
        model.addAttribute("maxAttempts", alerts.sender().maxAttempts());
        model.addAttribute("minReason", MIN_REASON);
        model.addAttribute("maxReason", MAX_REASON);
        model.addAttribute("title", "Problem " + id);
        return "problems/detail";
    }

    @GetMapping("/problems/{id}/accept")
    String acceptForm(@PathVariable("id") long id, Model model, HttpServletResponse response,
            RedirectAttributes redirect) {
        Optional<Problem> problem = realmId().flatMap(realm -> queries.problem(realm, id));
        if (problem.isEmpty()) {
            return Pages.notFound(response, model, "There is no problem " + id + " in this Canarealm.");
        }
        if (!problem.get().open()) {
            redirect.addFlashAttribute("message", alreadyClosed(problem.get()));
            return "redirect:/problems/" + id;
        }
        return form(problem.get(), "", null, model);
    }

    @PostMapping("/problems/{id}/accept")
    String accept(@PathVariable("id") long id, @RequestParam(name = "reason", required = false) String reason,
            Authentication authentication, Model model, HttpServletResponse response, RedirectAttributes redirect) {
        Optional<Long> realm = realmId();
        Optional<Problem> problem = realm.flatMap(realmId -> queries.problem(realmId, id));
        if (problem.isEmpty()) {
            return Pages.notFound(response, model, "There is no problem " + id + " in this Canarealm.");
        }
        String text = reason == null ? "" : reason.strip();
        if (problem.get().open() && (text.length() < MIN_REASON || text.length() > MAX_REASON)) {
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            String error = text.length() < MIN_REASON ? "Enter a reason, at least " + MIN_REASON + " characters."
                    : "The reason is too long: at most " + MAX_REASON + " characters.";
            return form(problem.get(), text.length() > MAX_REASON ? text.substring(0, MAX_REASON) : text, error, model);
        }
        SignedInUser user = SignedInUser.of(authentication);
        String by = user == null ? "unknown" : user.display();
        if (problem.get().open() && analysis.acceptProblem(realm.get(), id, by, text, formats.now())) {
            log.info("Problem {} was accepted in the web interface by {}", id, by);
            redirect.addFlashAttribute("message", "Problem " + id + " was accepted and closed. No \"fixed\" alert is"
                    + " sent.");
        } else {
            Problem now = queries.problem(realm.get(), id).orElse(problem.get());
            redirect.addFlashAttribute("message", alreadyClosed(now));
        }
        return "redirect:/problems/" + id;
    }

    private String form(Problem problem, String reason, String error, Model model) {
        model.addAttribute("problem", problem);
        model.addAttribute("reason", reason);
        model.addAttribute("error", error);
        model.addAttribute("minReason", MIN_REASON);
        model.addAttribute("maxReason", MAX_REASON);
        model.addAttribute("title", "Accept problem " + problem.id());
        return "problems/accept";
    }

    private String alreadyClosed(Problem problem) {
        String how = switch (problem.resolution() == null ? "" : problem.resolution()) {
            case "fixed" -> "fixed";
            case "replaced" -> "replaced";
            case "accepted" -> "accepted";
            default -> "closed";
        };
        return "Problem " + problem.id() + " was already closed (" + how + " at " + formats.time(problem.resolvedAt())
                + "). Nothing was changed.";
    }

    private List<HistoryLine> history(ProblemDetail detail) {
        Problem problem = detail.problem();
        List<HistoryLine> lines = new ArrayList<>();
        String origin = problem.openedChangeId() != null ? "change " + problem.openedChangeId()
                : "canary run " + problem.openedCanaryRunId();
        lines.add(line(problem.openedAt(), "Opened as " + problem.severity().toUpperCase(Locale.ROOT) + " by " + origin
                + "."));
        for (Long replaced : detail.replaces()) {
            lines.add(new HistoryLine("", "", "Replaces problem " + replaced + "."));
        }
        if (!problem.open()) {
            String closed = switch (problem.resolution() == null ? "" : problem.resolution()) {
                case "fixed" -> "Fixed by " + (problem.resolvedChangeId() != null ? "change " + problem.resolvedChangeId()
                        : "canary run " + problem.resolvedCanaryRunId()) + ".";
                case "replaced" -> "Replaced by " + (detail.replacedBy() == null ? "a newer problem"
                        : "problem " + detail.replacedBy()) + ".";
                case "accepted" -> JdbcAnalysisStore.ACCEPTED_BY_SETTING.equals(problem.acceptedBy())
                        ? "Accepted through the setting canarealm.problems.accepted."
                        : "Accepted by " + problem.acceptedBy() + ".";
                default -> "Closed.";
            };
            lines.add(line(problem.resolvedAt(), closed));
        }
        if (!detail.earlier().isEmpty()) {
            lines.add(new HistoryLine("", "", "Earlier problems with the same subject: " + String.join(", ",
                    detail.earlier().stream().map(link -> "problem " + link.id() + " ("
                            + (link.resolution() == null ? link.state() : link.resolution()) + ")").toList()) + "."));
        }
        return lines;
    }

    private HistoryLine line(Instant at, String text) {
        return new HistoryLine(formats.time(at), formats.iso(at), text);
    }

    private Optional<Long> realmId() {
        return queries.realmId(target.url(), target.realm());
    }

    private static ProblemFilter filter(String state) {
        if (state == null) {
            return ProblemFilter.OPEN;
        }
        return switch (state) {
            case "resolved" -> ProblemFilter.RESOLVED;
            case "accepted" -> ProblemFilter.ACCEPTED;
            case "all" -> ProblemFilter.ALL;
            default -> ProblemFilter.OPEN;
        };
    }
}
