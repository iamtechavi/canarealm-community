// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class LicensesController {

    @GetMapping("/licenses")
    String licenses(Model model) {
        model.addAttribute("title", "Third-party licenses");
        return "licenses";
    }
}
