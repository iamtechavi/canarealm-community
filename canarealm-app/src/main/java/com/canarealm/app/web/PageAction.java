// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

public record PageAction(String title, String text, String label, String href, String linkLabel, String linkHref) {

    public boolean button() {
        return label != null && href != null;
    }

    public boolean link() {
        return linkLabel != null && linkHref != null;
    }
}
