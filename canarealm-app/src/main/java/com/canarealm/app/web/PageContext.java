// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import java.util.List;

public record PageContext(String realm, String keycloakUrl, int openProblems, int openDanger, String userName,
        String userMethod, String notice, String noticeLevel, String licensedTo, boolean labProfile, String version,
        String commit, String csrfHeaders, boolean undoHistory, Realms realms) {

    public record Realms(boolean multi, String query, List<RealmLink> links, int allOpen, int allDanger,
            boolean overview, String notWatched) {

        public Realms {
            query = query == null ? "" : query;
            links = links == null ? List.of() : List.copyOf(links);
        }

        public static Realms single() {
            return new Realms(false, "", List.of(), 0, 0, false, null);
        }
    }

    public record RealmLink(String name, String href, boolean current, int open, int danger, String badge,
            String badgeStyle, String spoken, boolean samePage) {

        public RealmLink(String name, String href, boolean current, int open, int danger, String badge,
                String badgeStyle, String spoken) {
            this(name, href, current, open, danger, badge, badgeStyle, spoken, true);
        }

        public String currentValue() {
            return current ? samePage ? "page" : "true" : null;
        }
    }

    public PageContext {
        realms = realms == null ? Realms.single() : realms;
    }

    public boolean signedIn() {
        return userName != null;
    }

    public boolean multi() {
        return realms.multi();
    }

    public String link(String path) {
        if (realms.query().isEmpty()) {
            return path;
        }
        int hash = path.indexOf('#');
        String base = hash < 0 ? path : path.substring(0, hash);
        String fragment = hash < 0 ? "" : path.substring(hash);
        return base + (base.contains("?") ? "&" : "?") + realms.query() + fragment;
    }
}
