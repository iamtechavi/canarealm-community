// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.changes;

import com.canarealm.app.storage.JdbcUiQueries;
import com.canarealm.app.storage.JdbcUndoStore;
import com.canarealm.app.storage.UiRows.ChangeDetail;
import com.canarealm.app.storage.UiRows.ChangePage;
import com.canarealm.app.storage.UiRows.SnapshotCounts;
import com.canarealm.app.web.PageActions;
import com.canarealm.app.web.Pages;
import com.canarealm.app.web.undo.UndoController;
import com.canarealm.core.config.KeycloakTarget;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class ChangesController {

    private final JdbcUiQueries queries;
    private final KeycloakTarget target;
    private final JdbcUndoStore undo;
    private final ObjectProvider<PageActions> actions;

    public ChangesController(JdbcUiQueries queries, KeycloakTarget target, JdbcUndoStore undo,
            ObjectProvider<PageActions> actions) {
        this.queries = queries;
        this.target = target;
        this.undo = undo;
        this.actions = actions;
    }

    @GetMapping("/changes")
    String changes(@RequestParam(name = "page", required = false) Integer page, Model model) {
        int current = Pages.page(page);
        Optional<Long> realm = queries.realmId(target.url(), target.realm());
        ChangePage changes = realm.map(id -> queries.changes(id, (current - 1) * Pages.PAGE_SIZE, Pages.PAGE_SIZE))
                .orElse(new ChangePage(List.of(), 0));
        SnapshotCounts snapshots = realm.map(queries::snapshotCounts).orElse(new SnapshotCounts(0, null, 0));
        model.addAttribute("changes", changes);
        model.addAttribute("snapshots", snapshots);
        model.addAttribute("pager", new Pages.Pager("/changes", "", current, changes.total(), Pages.PAGE_SIZE));
        model.addAttribute("title", "Changes");
        return "changes/list";
    }

    @GetMapping("/changes/{id}")
    String change(@PathVariable("id") long id, @RequestParam(name = "view", required = false) String view, Model model,
            HttpServletResponse response) {
        Optional<Long> realm = queries.realmId(target.url(), target.realm());
        Optional<ChangeDetail> detail = realm.flatMap(realmId -> queries.changeDetail(realmId, id));
        if (detail.isEmpty()) {
            return Pages.notFound(response, model, "There is no change " + id + " in this Canarealm.");
        }
        ChangeDetail change = detail.get();
        model.addAttribute("change", change);
        PageActions pageActions = actions.getIfAvailable();
        model.addAttribute("action", pageActions == null ? null : pageActions.forChange(id).orElse(null));
        model.addAttribute("undoRuns", pageActions == null ? List.of()
                : undo.runsForChange(realm.get(), id).stream().map(UndoController::row).toList());
        if (!change.formatChange()) {
            model.addAttribute("diff", SnapshotDiff.of(change.previousContent(), change.currentContent()).result());
        }
        model.addAttribute("rename", change.items().stream().anyMatch(item -> item.sentence().contains(" was renamed ")));
        model.addAttribute("view", "unified".equals(view) ? "unified" : "split");
        model.addAttribute("title", "Change " + id);
        return "changes/detail";
    }

    @GetMapping("/changes/{id}/diff.txt")
    ResponseEntity<String> diffFile(@PathVariable("id") long id) {
        Optional<ChangeDetail> detail = queries.realmId(target.url(), target.realm())
                .flatMap(realm -> queries.changeDetail(realm, id));
        if (detail.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        ChangeDetail change = detail.get();
        String text = SnapshotDiff.of(change.previousContent(), change.currentContent())
                .unified("snapshot-" + change.previous().id() + ".json", "snapshot-" + change.current().id() + ".json");
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("canarealm-change-" + id + ".diff").build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(text);
    }
}
