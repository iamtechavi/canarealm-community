// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.realms;

import com.canarealm.app.check.WatchedRealms;
import com.canarealm.app.web.realms.RealmOverviewSource.Overview;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class RealmsController {

    private final WatchedRealms realms;
    private final ObjectProvider<RealmOverviewSource> overviews;

    public RealmsController(WatchedRealms realms, ObjectProvider<RealmOverviewSource> overviews) {
        this.realms = realms;
        this.overviews = overviews;
    }

    @GetMapping("/realms")
    String realms(@RequestParam(name = "sort", required = false) String sort, Model model) {
        RealmOverviewSource source = overviews.getIfAvailable();
        if (source == null || !realms.multi()) {
            return "redirect:/";
        }
        Overview overview = source.overview("name".equals(sort) ? "name" : "urgent");
        model.addAttribute("overview", overview);
        model.addAttribute("title", overview.danger() > 0 ? "(" + overview.danger() + " DANGER) All realms" : "All realms");
        return "realms";
    }
}
