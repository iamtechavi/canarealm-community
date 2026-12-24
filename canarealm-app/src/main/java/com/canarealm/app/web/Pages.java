// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.ui.Model;

public final class Pages {

    public static final int PAGE_SIZE = 25;
    public static final int MAX_PAGE = Integer.MAX_VALUE / PAGE_SIZE;

    private Pages() {
    }

    public static String notFound(HttpServletResponse response, Model model, String text) {
        response.setStatus(HttpStatus.NOT_FOUND.value());
        model.addAttribute("title", "Not found");
        model.addAttribute("text", text);
        return "not-found";
    }

    public static int page(Integer page) {
        return page == null || page < 1 ? 1 : Math.min(page, MAX_PAGE);
    }

    public record Pager(String path, String query, int page, int total, int size) {

        public int from() {
            return total == 0 ? 0 : (page - 1) * size + 1;
        }

        public int to() {
            return Math.min(total, page * size);
        }

        public boolean newer() {
            return page > 1;
        }

        public boolean older() {
            return page * size < total;
        }

        public String link(int target) {
            return path + "?" + (query == null || query.isEmpty() ? "" : query + "&") + "page=" + target;
        }
    }
}
