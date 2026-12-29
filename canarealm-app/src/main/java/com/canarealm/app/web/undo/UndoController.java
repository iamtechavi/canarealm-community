// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.undo;

import com.canarealm.app.storage.JdbcUiQueries;
import com.canarealm.app.storage.JdbcUndoStore;
import com.canarealm.app.storage.UiRows.CanaryRun;
import com.canarealm.app.storage.UiRows.ChangeDetail;
import com.canarealm.app.storage.UiRows.Problem;
import com.canarealm.app.storage.UiRows.ProblemLink;
import com.canarealm.app.storage.UndoRows.CanaryAfter;
import com.canarealm.app.storage.UndoRows.Run;
import com.canarealm.app.storage.UndoRows.RunPage;
import com.canarealm.app.storage.UndoRows.Step;
import com.canarealm.app.web.Formats;
import com.canarealm.app.web.Pages;
import com.canarealm.app.web.ScopedRealm;
import com.canarealm.app.web.security.SignedInUser;
import com.canarealm.core.snapshot.CanonicalJson;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
public class UndoController {

    public static final Duration ONCE_LIFETIME = Duration.ofMinutes(10);

    static final String ONCE_ATTRIBUTE = UndoController.class.getName() + ".once";

    private static final int MAX_TOKENS = 20;

    private static final Logger log = LoggerFactory.getLogger(UndoController.class);

    private final ObjectProvider<UndoDesk> desk;
    private final JdbcUndoStore store;
    private final JdbcUiQueries queries;
    private final Formats formats;
    private final SecureRandom random = new SecureRandom();

    public UndoController(ObjectProvider<UndoDesk> desk, JdbcUndoStore store, JdbcUiQueries queries, Clock clock) {
        this.desk = desk;
        this.store = store;
        this.queries = queries;
        this.formats = new Formats(clock);
    }

    public record StepLine(int seq, String sentence, String badge, String label, String line) {
    }

    public record ProblemLine(long id, String severity, String badge, String label, String reason) {
    }

    public record CanaryLine(long id, String badge, String label) {
    }

    public record Result(Run run, String badge, String label, String bannerStyle, String banner, List<StepLine> steps,
            Long previousSnapshotId, String previousHash, boolean same, String notSame, List<ProblemLine> problems,
            List<CanaryLine> canary) {
    }

    public record HistoryRow(Run run, String badge, String label, String steps) {
    }

    @GetMapping("/changes/{id}/undo")
    String preview(@PathVariable("id") long id, @RequestParam(name = "problem", required = false) Long problem,
            @RequestParam(name = "deletions", required = false) String deletions, ScopedRealm scope, Model model,
            HttpServletRequest request, HttpServletResponse response) {
        return page(id, new UndoRequest(problem, "skip".equals(deletions)), "undo/preview", scope, model, request,
                response);
    }

    @GetMapping("/changes/{id}/undo/confirm")
    String confirm(@PathVariable("id") long id, @RequestParam(name = "problem", required = false) Long problem,
            @RequestParam(name = "deletions", required = false) String deletions, ScopedRealm scope, Model model,
            HttpServletRequest request, HttpServletResponse response) {
        UndoRequest options = new UndoRequest(problem, "skip".equals(deletions));
        String view = page(id, options, "undo/confirm", scope, model, request, response);
        if (model.getAttribute("preview") instanceof UndoPreview preview && !preview.runnable()) {
            return "redirect:/changes/" + id + "/undo" + options.query();
        }
        return view;
    }

    @PostMapping("/changes/{id}/undo")
    String submit(@PathVariable("id") long id, @RequestParam Map<String, String> form, Authentication authentication,
            ScopedRealm scope, Model model, HttpServletRequest request, HttpServletResponse response,
            RedirectAttributes redirect) {
        UndoDesk undo = desk.getIfAvailable();
        if (undo == null) {
            return Pages.notFound(response, model, "There is no undo in this Canarealm.");
        }
        UndoRequest options = new UndoRequest(number(form.get("problem")), "skip".equals(form.get("deletions")));
        String back = "redirect:/changes/" + id + "/undo" + options.query();
        String once = form.getOrDefault("once", "");
        String digest = form.getOrDefault("plan", "");
        HttpSession session = request.getSession();
        Once token = take(session, once);
        if (token == null) {
            Long sent = sent(session, once);
            if (sent != null) {
                redirect.addFlashAttribute("message", "This undo was already sent. Here is its result.");
                redirect.addFlashAttribute("messageStyle", "info");
                return "redirect:/undo/" + sent;
            }
            if (inFlight(session, once)) {
                Optional<Run> running = scope.realmId().flatMap(store::runningRun);
                redirect.addFlashAttribute("message", "This undo was already sent and is still running."
                        + (running.isPresent() ? " Here is its progress." : " Its result is in the Undo history."));
                redirect.addFlashAttribute("messageStyle", "info");
                return running.map(run -> "redirect:/undo/" + run.id()).orElse("redirect:" + scope.link("/undo"));
            }
            redirect.addFlashAttribute("message", expired());
            redirect.addFlashAttribute("messageStyle", "warning");
            return back;
        }
        if (token.changeId() != id || !token.digest().equals(digest) || !token.request().equals(options)
                || token.createdAt().plus(ONCE_LIFETIME).isBefore(formats.now())) {
            landed(session, once);
            redirect.addFlashAttribute("message", expired());
            redirect.addFlashAttribute("messageStyle", "warning");
            return back;
        }
        Map<String, String> typed = new LinkedHashMap<>();
        form.forEach((name, value) -> {
            if (name.startsWith("confirm-")) {
                typed.put(name, value);
            }
        });
        SignedInUser user = SignedInUser.of(authentication);
        UndoSubmission result;
        try {
            result = undo.submit(id, options, digest, typed, user == null ? "unknown" : user.display());
            if (result.kind() == UndoSubmission.Kind.STARTED) {
                remember(session, once, result.runId());
            }
        } finally {
            landed(session, once);
        }
        switch (result.kind()) {
            case STARTED -> {
                return "redirect:/undo/" + result.runId();
            }
            case INVALID_CONFIRMATION -> {
                response.setStatus(HttpStatus.BAD_REQUEST.value());
                show(result.preview(), "undo/confirm", scope, model, request, result.errors(), typed);
                return "undo/confirm";
            }
            case NOT_FOUND -> {
                return Pages.notFound(response, model, "There is no change " + id + " in this Canarealm.");
            }
            default -> {
                redirect.addFlashAttribute("message", result.message());
                redirect.addFlashAttribute("messageStyle", "warning");
                return back;
            }
        }
    }

    @GetMapping("/undo/{id}")
    String result(@PathVariable("id") long id, ScopedRealm scope, Model model, HttpServletResponse response) {
        Optional<Long> realm = scope.realmId();
        Optional<Run> found = desk.getIfAvailable() == null ? Optional.empty()
                : realm.flatMap(realmId -> store.run(realmId, id));
        if (found.isEmpty()) {
            return Pages.notFound(response, model, "There is no undo " + id + " in this Canarealm.");
        }
        Run run = found.get();
        Optional<ChangeDetail> change = queries.changeDetail(run.realmId(), run.changeId());
        model.addAttribute("result", result(run, store.steps(run.id()), change, realm.get()));
        model.addAttribute("title", "Undo " + id);
        return "undo/result";
    }

    @GetMapping("/undo")
    String history(@RequestParam(name = "page", required = false) Integer page, ScopedRealm scope, Model model,
            HttpServletResponse response) {
        if (desk.getIfAvailable() == null) {
            return Pages.notFound(response, model, "There is no undo in this Canarealm.");
        }
        int current = Pages.page(page);
        RunPage runs = scope.realmId().map(realm -> store.runs(realm, (current - 1) * Pages.PAGE_SIZE, Pages.PAGE_SIZE))
                .orElse(new RunPage(List.of(), 0));
        model.addAttribute("rows", runs.runs().stream().map(UndoController::row).toList());
        model.addAttribute("pager", new Pages.Pager("/undo", scope.query(), current, runs.total(), Pages.PAGE_SIZE));
        model.addAttribute("title", "Undo history");
        return "undo/history";
    }

    public static HistoryRow row(Run run) {
        String[] outcome = outcome(run.outcome());
        String steps = run.written() + " of " + run.stepCount() + (run.stepCount() == 1 ? " step" : " steps")
                + " written" + (run.failed() > 0 ? ", " + run.failed() + " failed" : "")
                + (run.unknown() > 0 ? ", " + run.unknown() + " unknown" : "");
        return new HistoryRow(run, outcome[0], outcome[1], steps);
    }

    private String page(long id, UndoRequest options, String view, ScopedRealm scope, Model model,
            HttpServletRequest request, HttpServletResponse response) {
        UndoDesk undo = desk.getIfAvailable();
        if (undo == null) {
            return Pages.notFound(response, model, "There is no undo in this Canarealm.");
        }
        Optional<UndoPreview> preview = undo.preview(id, options);
        if (preview.isEmpty()) {
            return Pages.notFound(response, model, "There is no change " + id + " in this Canarealm.");
        }
        show(preview.get(), view, scope, model, request, Map.of(), Map.of());
        return view;
    }

    private void show(UndoPreview preview, String view, ScopedRealm scope, Model model, HttpServletRequest request,
            Map<String, String> errors, Map<String, String> typed) {
        model.addAttribute("preview", preview);
        model.addAttribute("errors", errors);
        model.addAttribute("typed", typed);
        model.addAttribute("query", preview.request().query());
        model.addAttribute("otherQuery", preview.request().withDeletions(!preview.skipDeletions()).query());
        if (preview.runnable()) {
            model.addAttribute("once", issue(request.getSession(), preview));
        }
        Long problemId = preview.request().problemId();
        model.addAttribute("problemId", problemId != null && scope.realmId()
                .flatMap(realm -> queries.problem(realm, problemId)).isPresent() ? problemId : null);
        model.addAttribute("title", ("undo/confirm".equals(view) ? "Confirm undo of change " : "Undo change ")
                + preview.changeId());
    }

    private Result result(Run run, List<Step> steps, Optional<ChangeDetail> change, long realmId) {
        String[] outcome = outcome(run.outcome());
        long changeId = run.changeId();
        List<StepLine> lines = new ArrayList<>();
        int stoppedAt = 0;
        int unknownAt = 0;
        for (Step step : steps) {
            lines.add(stepLine(step, changeId));
            if (stoppedAt == 0 && ("failed".equals(step.status()) || "unknown".equals(step.status()))) {
                stoppedAt = step.seq();
            }
            if (unknownAt == 0 && "unknown".equals(step.status())) {
                unknownAt = step.seq();
            }
        }
        List<String> notExact = notExact(realmId, run);
        String style;
        String banner;
        switch (run.outcome()) {
            case "running" -> {
                style = "info";
                banner = "Running since " + formats.clock(run.startedAt()) + ". Reload the page for the result.";
            }
            case "interrupted" -> {
                style = "danger";
                banner = "Interrupted. Canarealm stopped while this undo was running. " + written(run)
                        + " Whether the other steps were written is not known. The next check shows the state of the"
                        + " realm.";
            }
            case "stopped" -> {
                style = "warning";
                if (unknownAt > 0) {
                    banner = "Stopped at step " + unknownAt + " of " + run.stepCount() + ": Canarealm does not know"
                            + " whether this step was written. " + written(run) + " "
                            + (run.resultSnapshotId() != null ? "The check below shows what Keycloak has now."
                                    : "The next check shows what Keycloak has now.")
                            + " Look at the realm before you start Undo… again.";
                } else if (run.written() == 0) {
                    banner = "Stopped before the first write. Nothing was changed in Keycloak."
                            + (run.errorMessage() == null ? "" : " " + run.errorMessage());
                } else {
                    banner = "Stopped at step " + stoppedAt + " of " + run.stepCount() + ". " + written(run)
                            + " The realm is partly undone. Steps that were done stay done. To finish, fix the cause"
                            + " shown at that step and open Undo… on change " + changeId + " again: Canarealm skips the"
                            + " steps that are already as before. Or do the rest by hand.";
                }
            }
            default -> {
                boolean different = steps.stream().anyMatch(step -> "different".equals(step.status()));
                boolean unchecked = run.written() > 0 && (run.resultHash() == null
                        || steps.stream().anyMatch(step -> "unchecked".equals(step.status())));
                boolean partly = run.resultHash() != null && change.isPresent()
                        && !run.resultHash().equals(change.get().previous().hash());
                if (run.written() == 0) {
                    style = "neutral";
                    banner = "Nothing to write: Keycloak already had the settings from before change " + changeId + ".";
                } else if (unchecked) {
                    style = "warning";
                    banner = "Written, not checked yet: the check after the undo did not run or failed. The next"
                            + " scheduled check shows whether Keycloak is back as before change " + changeId + ".";
                } else if (different) {
                    style = "warning";
                    banner = "Done, but Keycloak shows other values afterwards for some steps. Someone may be changing"
                            + " these settings right now.";
                } else if (partly) {
                    style = "ok";
                    banner = "Done. Every step was written and checked. The realm is not exactly as before change "
                            + changeId + (notExact.isEmpty() ? "; the check below says why."
                                    : ": " + String.join("; ", notExact) + ".");
                } else {
                    style = "ok";
                    banner = "Done. Keycloak has the settings from before change " + changeId + " again.";
                }
            }
        }
        Long previousId = change.map(detail -> detail.previous().id()).orElse(null);
        String previousHash = change.map(detail -> detail.previous().hash()).orElse(null);
        boolean same = run.resultHash() != null && previousHash != null && run.resultHash().equals(previousHash);
        String notSame = notExact.isEmpty() ? "because not everything was undone or other settings changed too"
                : "because " + String.join("; ", notExact);
        List<Long> ids = new ArrayList<>();
        if (change.isPresent()) {
            change.get().opened().stream().map(ProblemLink::id).forEach(ids::add);
            for (CanaryRun canary : change.get().canaryRuns()) {
                canary.opened().stream().map(ProblemLink::id).filter(pid -> !ids.contains(pid)).forEach(ids::add);
            }
        }
        List<CanaryLine> canary = new ArrayList<>();
        List<Long> canaryIds = new ArrayList<>();
        if (run.resultChangeId() != null) {
            store.problemsClosedBy(realmId, run.resultChangeId()).stream().filter(pid -> !ids.contains(pid))
                    .forEach(ids::add);
            queries.changeDetail(realmId, run.resultChangeId()).ifPresent(result -> result.canaryRuns()
                    .forEach(canaryRun -> {
                        canaryIds.add(canaryRun.id());
                        canary.add(new CanaryLine(canaryRun.id(), formats.canaryStyle(canaryRun.outcome()),
                                formats.canaryOutcome(canaryRun.outcome()).toLowerCase(Locale.ROOT)));
                    }));
        }
        if (run.finishedAt() != null) {
            for (CanaryAfter after : store.canaryRunsDuring(realmId, run.startedAt(), run.finishedAt())) {
                if (!canaryIds.contains(after.id())) {
                    canaryIds.add(after.id());
                    canary.add(new CanaryLine(after.id(), formats.canaryStyle(after.outcome()),
                            formats.canaryOutcome(after.outcome()).toLowerCase(Locale.ROOT)));
                }
            }
        }
        List<ProblemLine> problems = new ArrayList<>();
        for (Long problemId : ids) {
            queries.problem(realmId, problemId).ifPresent(problem -> problems.add(problemLine(problem)));
        }
        return new Result(run, outcome[0], outcome[1], style, banner, lines, previousId, previousHash, same, notSame,
                problems, canary);
    }

    private List<String> notExact(long realmId, Run run) {
        List<String> reasons = new ArrayList<>();
        try {
            store.planJson(realmId, run.id()).map(CanonicalJson::parse).ifPresent(plan -> plan.path("notExact")
                    .forEach(reason -> {
                        if (reason.isString() && !reason.stringValue().isBlank()) {
                            reasons.add(reason.stringValue());
                        }
                    }));
        } catch (RuntimeException e) {
            log.debug("The plan of undo {} could not be read", run.id());
        }
        return reasons;
    }

    private StepLine stepLine(Step step, long changeId) {
        String at = step.finishedAt() == null ? "" : " at " + formats.clock(step.finishedAt());
        return switch (step.status()) {
            case "done" -> new StepLine(step.seq(), step.sentence(), "ok", "Done", "Written" + at
                    + " and checked: Keycloak now has the value from before change " + changeId + ".");
            case "already" -> new StepLine(step.seq(), step.sentence(), "neutral", "Already as before",
                    "Keycloak already had the value from before change " + changeId + ". Nothing was written.");
            case "different" -> new StepLine(step.seq(), step.sentence(), "warning", "Different", "Written" + at
                    + ", but Keycloak shows another value afterwards. Someone may be changing this setting right now.");
            case "unchecked" -> new StepLine(step.seq(), step.sentence(), "warning", "Written", "Written" + at
                    + ". The check after the undo did not run, so the next check shows the result.");
            case "failed" -> new StepLine(step.seq(), step.sentence(), "danger", "Failed",
                    step.detail() == null ? "Not written." : step.detail());
            case "unknown" -> new StepLine(step.seq(), step.sentence(), "warning", "Unknown", step.detail() == null
                    ? "Canarealm does not know whether this step was written; the next check shows it." : step.detail());
            case "not-run" -> new StepLine(step.seq(), step.sentence(), "outline", "Not run",
                    "Not run, because an earlier step failed.");
            default -> new StepLine(step.seq(), step.sentence(), "info", "Waiting", "Not written yet.");
        };
    }

    private ProblemLine problemLine(Problem problem) {
        String resolution = problem.resolution() == null ? "" : problem.resolution();
        return switch (resolution) {
            case "fixed" -> new ProblemLine(problem.id(), problem.severity(), "ok", "FIXED", problem.resolvedReason());
            case "accepted" -> new ProblemLine(problem.id(), problem.severity(), "neutral", "ACCEPTED", null);
            case "replaced" -> new ProblemLine(problem.id(), problem.severity(), "replaced", "REPLACED", null);
            default -> new ProblemLine(problem.id(), problem.severity(), "outline", "OPEN", null);
        };
    }

    private static String written(Run run) {
        return run.written() == 0 ? "No step was written." : run.written() == 1 ? "1 step was written."
                : run.written() + " steps were written.";
    }

    private static String[] outcome(String outcome) {
        return switch (outcome) {
            case "running" -> new String[] {"info", "Running"};
            case "done" -> new String[] {"ok", "Done"};
            case "stopped" -> new String[] {"warning", "Stopped"};
            default -> new String[] {"danger", "Interrupted"};
        };
    }

    private static String expired() {
        return "Not run: this confirmation is no longer valid (older than " + ONCE_LIFETIME.toMinutes()
                + " minutes, or the plan changed). Nothing was changed. Look at the plan again.";
    }

    private static Long number(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private record Once(long changeId, UndoRequest request, String digest, Instant createdAt) {
    }

    private static final class Tokens {

        private final Map<String, Once> open = new LinkedHashMap<>();
        private final Map<String, Long> sent = new LinkedHashMap<>();
        private final Set<String> inFlight = new HashSet<>();
    }

    private String issue(HttpSession session, UndoPreview preview) {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        String once = HexFormat.of().formatHex(bytes);
        Tokens tokens = tokens(session);
        synchronized (tokens) {
            tokens.open.put(once, new Once(preview.changeId(), preview.request(), preview.digest(), formats.now()));
            while (tokens.open.size() > MAX_TOKENS) {
                tokens.open.remove(tokens.open.keySet().iterator().next());
            }
        }
        return once;
    }

    private Once take(HttpSession session, String once) {
        Tokens tokens = tokens(session);
        synchronized (tokens) {
            Once token = tokens.open.remove(once);
            if (token != null) {
                tokens.inFlight.add(once);
            }
            return token;
        }
    }

    private boolean inFlight(HttpSession session, String once) {
        Tokens tokens = tokens(session);
        synchronized (tokens) {
            return tokens.inFlight.contains(once);
        }
    }

    private void landed(HttpSession session, String once) {
        Tokens tokens = tokens(session);
        synchronized (tokens) {
            tokens.inFlight.remove(once);
        }
    }

    private Long sent(HttpSession session, String once) {
        Tokens tokens = tokens(session);
        synchronized (tokens) {
            return tokens.sent.get(once);
        }
    }

    private void remember(HttpSession session, String once, Long runId) {
        Tokens tokens = tokens(session);
        synchronized (tokens) {
            tokens.sent.put(once, runId);
            while (tokens.sent.size() > MAX_TOKENS) {
                tokens.sent.remove(tokens.sent.keySet().iterator().next());
            }
        }
        log.debug("Undo {} was started from the web interface", runId);
    }

    private static Tokens tokens(HttpSession session) {
        synchronized (session) {
            Object tokens = session.getAttribute(ONCE_ATTRIBUTE);
            if (tokens instanceof Tokens found) {
                return found;
            }
            Tokens created = new Tokens();
            session.setAttribute(ONCE_ATTRIBUTE, created);
            return created;
        }
    }
}
