// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.canary;

import com.canarealm.app.storage.JdbcUiQueries;
import com.canarealm.app.storage.UiRows.CanaryRun;
import com.canarealm.app.storage.UiRows.Problem;
import com.canarealm.app.web.CanaryOverview;
import com.canarealm.app.web.ProStatus;
import com.canarealm.app.web.ProStatusSource;
import com.canarealm.core.config.KeycloakTarget;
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
    private final KeycloakTarget target;
    private final ProStatusSource pro;
    private final ObjectProvider<CanaryOverview> overview;

    public CanaryController(JdbcUiQueries queries, KeycloakTarget target, ProStatusSource pro,
            ObjectProvider<CanaryOverview> overview) {
        this.queries = queries;
        this.target = target;
        this.pro = pro;
        this.overview = overview;
    }

    public record View(CanaryOverview overview, List<CanaryRun> runs, int total, CanaryRun last, Long lastLifetime,
            Problem openProblem, int errorsInARow) {
    }

    @GetMapping("/canary")
    String canary(Model model) {
        model.addAttribute("title", "Token canary");
        CanaryOverview settings = overview.getIfAvailable();
        ProStatus status = pro.current();
        if (!status.on(ProStatus.TOKEN_CANARY) || settings == null) {
            model.addAttribute("feature", "canary");
            model.addAttribute("pro", status);
            return "pro-feature";
        }
        Optional<Long> realm = queries.realmId(target.url(), target.realm());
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
