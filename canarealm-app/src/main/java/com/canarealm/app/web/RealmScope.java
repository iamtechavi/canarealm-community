// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import com.canarealm.app.check.WatchedRealms;
import com.canarealm.app.storage.JdbcUiQueries;
import com.canarealm.app.storage.UiRows.RealmRow;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongFunction;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
public class RealmScope implements WebMvcConfigurer {

    public static final String ATTRIBUTE = RealmScope.class.getName() + ".realm";

    static final Set<String> LIST_PAGES = Set.of("/", "/changes", "/problems", "/canary", "/undo");

    private final WatchedRealms realms;
    private final JdbcUiQueries queries;

    public RealmScope(WatchedRealms realms, JdbcUiQueries queries) {
        this.realms = realms;
        this.queries = queries;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new Interceptor()).excludePathPatterns("/assets/**", "/error", "/login", "/login/**",
                "/actuator/**");
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new Resolver());
    }

    public ScopedRealm current(HttpServletRequest request) {
        if (request.getAttribute(ATTRIBUTE) instanceof ScopedRealm scope) {
            return scope;
        }
        return primary();
    }

    public ScopedRealm primary() {
        return of(realms.primary());
    }

    public ScopedRealm of(String name) {
        String url = realms.primaryTarget().url().toString();
        Long id = queries.realmId(realms.primaryTarget().url(), name).orElse(null);
        return new ScopedRealm(name, url, id, realms.isWatched(name), realms.multi(), name.equals(realms.primary()));
    }

    public boolean known(String name) {
        return realms.isWatched(name) || queries.realmId(realms.primaryTarget().url(), name).isPresent();
    }

    ScopedRealm resolve(HttpServletRequest request) {
        String pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) instanceof String found
                ? found : "";
        Optional<LongFunction<Optional<RealmRow>>> lookup = rowLookup(pattern);
        if (lookup.isPresent()) {
            Optional<Long> id = id(request);
            Optional<RealmRow> row = id.flatMap(value -> lookup.get().apply(value));
            if (row.isPresent() && row.get().serverUrl().equals(realms.primaryTarget().url().toString())) {
                return of(row.get().name());
            }
            return primary();
        }
        String asked = request.getParameter("realm");
        if (asked == null || asked.isEmpty()) {
            return primary();
        }
        if (!known(asked)) {
            throw new UnknownRealmException(unknown(asked));
        }
        return of(asked);
    }

    String unknown(String asked) {
        List<String> watched = realms.watched();
        if (watched.size() == 1) {
            return "Canarealm watches one realm, " + watched.getFirst() + ", and knows no realm called '" + asked + "'.";
        }
        return "Canarealm does not watch a realm called '" + asked + "'. It watches " + String.join(", ", watched) + ".";
    }

    private Optional<LongFunction<Optional<RealmRow>>> rowLookup(String pattern) {
        Map<String, LongFunction<Optional<RealmRow>>> lookups = Map.of(
                "/problems/{id}", queries::realmOfProblem,
                "/problems/{id}/accept", queries::realmOfProblem,
                "/changes/{id}", queries::realmOfChange,
                "/changes/{id}/diff.txt", queries::realmOfChange,
                "/changes/{id}/undo", queries::realmOfChange,
                "/changes/{id}/undo/confirm", queries::realmOfChange,
                "/undo/{id}", queries::realmOfUndoRun);
        return Optional.ofNullable(lookups.get(pattern));
    }

    private static Optional<Long> id(HttpServletRequest request) {
        if (!(request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> variables)) {
            return Optional.empty();
        }
        Object value = variables.get("id");
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(value.toString()));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private final class Interceptor implements HandlerInterceptor {

        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
                throws Exception {
            if (!(handler instanceof HandlerMethod)) {
                return true;
            }
            String pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) instanceof String found
                    ? found : "";
            String asked = request.getParameter("realm");
            if ((asked == null || asked.isEmpty()) && "GET".equals(request.getMethod()) && LIST_PAGES.contains(pattern)
                    && realms.multi()) {
                String query = withoutRealm(request.getQueryString());
                response.sendRedirect(request.getRequestURI() + "?" + (query.isEmpty() ? "" : query + "&") + "realm="
                        + ScopedRealm.encode(realms.primary()));
                return false;
            }
            request.setAttribute(ATTRIBUTE, resolve(request));
            return true;
        }
    }

    static String withoutRealm(String query) {
        if (query == null || query.isEmpty()) {
            return "";
        }
        return Arrays.stream(query.split("&")).filter(part -> !part.isEmpty() && !part.equals("realm")
                && !part.startsWith("realm=")).collect(Collectors.joining("&"));
    }

    private final class Resolver implements HandlerMethodArgumentResolver {

        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return ScopedRealm.class.equals(parameter.getParameterType());
        }

        @Override
        public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container,
                NativeWebRequest request, WebDataBinderFactory binders) {
            HttpServletRequest servlet = request.getNativeRequest(HttpServletRequest.class);
            return servlet == null ? primary() : current(servlet);
        }
    }
}
