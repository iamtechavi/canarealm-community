// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import com.canarealm.app.check.WatchedRealms;
import com.canarealm.app.storage.JdbcUiQueries;
import com.canarealm.app.storage.UiRows.ProblemCounts;
import com.canarealm.app.web.realms.RealmOverviewSource;
import com.canarealm.app.web.security.SignedInUser;
import com.canarealm.app.web.undo.UndoDesk;
import com.canarealm.core.CanarealmVersion;
import com.canarealm.core.snapshot.CanonicalJson;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.servlet.ModelAndView;
import tools.jackson.databind.node.JsonNodeFactory;

@ControllerAdvice(basePackages = "com.canarealm.app.web")
public class PageModelAdvice {

    private static final ProblemCounts NONE = new ProblemCounts(0, 0);

    private final JdbcUiQueries queries;
    private final WatchedRealms realms;
    private final RealmScope scope;
    private final ProStatusSource pro;
    private final Environment environment;
    private final Formats formats;
    private final ObjectProvider<UndoDesk> undo;
    private final ObjectProvider<RealmOverviewSource> overviews;

    public PageModelAdvice(JdbcUiQueries queries, WatchedRealms realms, RealmScope scope, ProStatusSource pro,
            Environment environment, Clock clock, ObjectProvider<UndoDesk> undo,
            ObjectProvider<RealmOverviewSource> overviews) {
        this.undo = undo;
        this.overviews = overviews;
        this.queries = queries;
        this.realms = realms;
        this.scope = scope;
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
        return context(request, authentication, scope.current(request));
    }

    @ExceptionHandler(UnknownRealmException.class)
    ModelAndView unknownRealm(UnknownRealmException e, HttpServletRequest request, HttpServletResponse response) {
        response.setStatus(HttpStatus.NOT_FOUND.value());
        Authentication authentication = request.getUserPrincipal() instanceof Authentication found ? found : null;
        ModelAndView view = new ModelAndView("not-found");
        view.addObject("page", context(request, authentication, scope.primary()));
        view.addObject("fmt", formats);
        view.addObject("title", "Not found");
        view.addObject("text", e.getMessage());
        view.setStatus(HttpStatus.NOT_FOUND);
        return view;
    }

    private PageContext context(HttpServletRequest request, Authentication authentication, ScopedRealm realm) {
        SignedInUser user = SignedInUser.of(authentication);
        String commit = environment.getProperty("git.commit.id.abbrev", "");
        boolean lab = Arrays.asList(environment.getActiveProfiles()).contains("local");
        ProStatus status = pro.current();
        ProblemCounts counts = NONE;
        PageContext.Realms realmsView = PageContext.Realms.single();
        if (user != null) {
            Map<Long, ProblemCounts> open = queries.openCountsByRealm();
            counts = realm.realmId().map(id -> open.getOrDefault(id, NONE)).orElse(NONE);
            realmsView = realmsView(request, realm, open);
        }
        return new PageContext(realm.name(), realm.serverUrl(), counts.total(), counts.danger(),
                user == null ? null : user.name(), user == null ? null : user.method(), status.notice().text(),
                status.notice().level(), status.licensedTo(), lab, CanarealmVersion.version(), commit,
                csrfHeaders(request), user != null && undo.getIfAvailable() != null, realmsView);
    }

    private PageContext.Realms realmsView(HttpServletRequest request, ScopedRealm realm, Map<Long, ProblemCounts> open) {
        String notWatched = realm.watched() ? null : notWatched(realm.name());
        RealmOverviewSource source = overviews.getIfAvailable();
        if (source == null || !realms.multi()) {
            return new PageContext.Realms(false, realm.query(), List.of(), 0, 0, false, notWatched);
        }
        String requested = request.getRequestURI().substring(request.getContextPath().length());
        String path = switchPath(requested);
        boolean listPage = path.equals(requested.isEmpty() ? "/" : requested);
        return source.switcher(realm, path, listPage, listPage ? keptFilters(request) : "", open, notWatched);
    }

    private String notWatched(String name) {
        String reason = realms.settings().listedByName(name) && realms.refusal().isPresent() ? realms.refusal().get()
                : realms.entries().stream().filter(entry -> !entry.watched() && entry.name().equals(name))
                        .map(WatchedRealms.Entry::notWatched).findFirst().orElse("it is no longer configured or listed");
        return "Realm " + name + " is not watched now: " + reason + ". This page shows what Canarealm stored until then.";
    }

    static String keptFilters(HttpServletRequest request) {
        StringBuilder kept = new StringBuilder();
        for (String name : List.of("state", "sort")) {
            String value = request.getParameter(name);
            if (value != null && !value.isEmpty() && value.length() <= 20 && value.chars().allMatch(c -> c >= 'a'
                    && c <= 'z' || c == '-')) {
                kept.append(name).append('=').append(value).append('&');
            }
        }
        return kept.toString();
    }

    static String switchPath(String path) {
        for (String prefix : List.of("/changes", "/problems", "/canary", "/undo", "/settings", "/licenses", "/realms")) {
            if (path.equals(prefix) || path.startsWith(prefix + "/")) {
                return prefix;
            }
        }
        return "/";
    }

    private static String csrfHeaders(HttpServletRequest request) {
        if (!(request.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken token)) {
            return "{}";
        }
        return CanonicalJson.write(JsonNodeFactory.instance.objectNode().put(token.getHeaderName(), token.getToken()));
    }
}
