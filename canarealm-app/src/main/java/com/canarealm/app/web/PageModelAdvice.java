// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import com.canarealm.app.storage.JdbcUiQueries;
import com.canarealm.app.storage.UiRows.ProblemCounts;
import com.canarealm.app.web.security.SignedInUser;
import com.canarealm.app.web.undo.UndoDesk;
import com.canarealm.core.CanarealmVersion;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.snapshot.CanonicalJson;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.Arrays;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import tools.jackson.databind.node.JsonNodeFactory;

@ControllerAdvice(basePackages = "com.canarealm.app.web")
public class PageModelAdvice {

    private static final ProblemCounts NONE = new ProblemCounts(0, 0);

    private final JdbcUiQueries queries;
    private final KeycloakTarget target;
    private final ProStatusSource pro;
    private final Environment environment;
    private final Formats formats;
    private final ObjectProvider<UndoDesk> undo;

    public PageModelAdvice(JdbcUiQueries queries, KeycloakTarget target, ProStatusSource pro, Environment environment,
            Clock clock, ObjectProvider<UndoDesk> undo) {
        this.undo = undo;
        this.queries = queries;
        this.target = target;
        this.pro = pro;
        this.environment = environment;
        this.formats = new Formats(clock);
    }

    @ModelAttribute("fmt")
    Formats formats() {
        return formats;
    }

    @ModelAttribute("page")
    PageContext page(HttpServletRequest request, Authentication authentication) {
        SignedInUser user = SignedInUser.of(authentication);
        ProblemCounts counts = user == null ? NONE : queries.realmId(target.url(), target.realm())
                .map(queries::openCounts).orElse(NONE);
        String commit = environment.getProperty("git.commit.id.abbrev", "");
        boolean lab = Arrays.asList(environment.getActiveProfiles()).contains("local");
        ProStatus status = pro.current();
        return new PageContext(target.realm(), target.url().toString(), counts.total(), counts.danger(),
                user == null ? null : user.name(), user == null ? null : user.method(), status.notice().text(),
                status.notice().level(), status.licensedTo(), lab, CanarealmVersion.version(), commit,
                csrfHeaders(request), user != null && undo.getIfAvailable() != null);
    }

    private static String csrfHeaders(HttpServletRequest request) {
        if (!(request.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken token)) {
            return "{}";
        }
        return CanonicalJson.write(JsonNodeFactory.instance.objectNode().put(token.getHeaderName(), token.getToken()));
    }
}
