// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

public record PageContext(String realm, String keycloakUrl, int openProblems, int openDanger, String userName,
        String userMethod, String notice, String noticeLevel, String licensedTo, boolean labProfile, String version,
        String commit, String csrfHeaders, boolean undoHistory) {

    public boolean signedIn() {
        return userName != null;
    }
}
