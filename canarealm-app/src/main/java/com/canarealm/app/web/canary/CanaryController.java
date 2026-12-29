// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.canary;

import com.canarealm.app.storage.JdbcUiQueries;
import com.canarealm.app.storage.UiRows.CanaryRun;
import com.canarealm.app.storage.UiRows.Problem;
import com.canarealm.app.web.CanaryOverview;
import com.canarealm.app.web.CanaryOverviews;
import com.canarealm.app.web.ProStatus;
import com.canarealm.app.web.ProStatusSource;
import com.canarealm.app.web.ScopedRealm;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class CanaryController {

    static final int RUNS = 50;

    private final JdbcUiQueries queries;
    private final ProStatusSource pro;
    private final ObjectProvider<CanaryOverview> overview;
    private final ObjectProvider<CanaryOverviews> overviews;

    public CanaryController(JdbcUiQueries queries, ProStatusSource pro, ObjectProvider<CanaryOverview> overview,
            ObjectProvider<CanaryOverviews> overviews) {
        this.queries = queries;
        this.pro = pro;
        this.overview = overview;
        this.overviews = overviews;
    }

    public record View(CanaryOverview overview, List<CanaryRun> runs, int total, CanaryRun last, Long lastLifetime,
            Problem openProblem, int errorsInARow) {
    }

    @GetMapping("/canary")
    String canary(ScopedRealm scope, Model model) {
        model.addAttribute("title", "Token canary");
        CanaryOverview primary = overview.getIfAvailable();
        ProStatus status = pro.current();
        if (!status.on(ProStatus.TOKEN_CANARY) || primary == null) {
            model.addAttribute("feature", "canary");
            model.addAttribute("pro", status);
            return "pro-feature";
        }
        CanaryOverview settings = CanaryOverviews.of(overviews.getIfAvailable(), primary, scope);
        if (settings == null) {
            model.addAttribute("realmName", scope.name());
            return "canary-none";
        }
        Optional<Long> realm = scope.realmId();
        List<CanaryRun> runs = realm.map(id -> queries.canaryRuns(id, settings.clientId(), RUNS)).orElse(List.of());
        int errors = 0;
        while (errors < runs.size() && "error".equals(runs.get(errors).outcome())) {
            errors++;
        }
        model.addAttribute("view", new View(settings, runs,
                realm.map(id -> queries.canaryRunCount(id, settings.clientId())).orElse(0),
                runs.isEmpty() ? null : runs.getFirst(),
                realm.flatMap(id -> queries.lastTokenLifetime(id, settings.clientId())).orElse(null),
                realm.flatMap(queries::openCanaryProblem).orElse(null), errors));
        return "canary";
    }
}
