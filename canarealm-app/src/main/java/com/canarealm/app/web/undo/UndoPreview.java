// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.undo;

import java.time.Instant;
import java.util.List;

public record UndoPreview(long changeId, Status status, String title, String text, Instant checkedAt, String realm,
        String keycloakUrl, List<Step> steps, List<Manual> manual, String after, Writer writer, String rights,
        String writerHelp, int deletions, boolean skipDeletions, String realmConfirm, String weakenText, String digest,
        UndoRequest request, boolean canary) {

    public enum Status {
        READY,
        NOTHING,
        NEEDS_WRITER,
        REFUSED
    }

    public record Step(int seq, String sentence, String undoes, String note, String now, String state, String rights,
            String confirmName, String confirmLabel, List<ProblemRef> fixes) {

        public Step {
            fixes = List.copyOf(fixes);
        }

        public boolean typed() {
            return confirmName != null;
        }

        public boolean conflict() {
            return "conflict".equals(state);
        }
    }

    public record ProblemRef(long id, String severity) {
    }

    public record Manual(String sentence, String reason, String how) {
    }

    public record Writer(String clientId, String realm, String writesTo) {
    }

    public UndoPreview {
        steps = List.copyOf(steps);
        manual = List.copyOf(manual);
    }

    public boolean runnable() {
        return status == Status.READY;
    }

    public List<Step> typedSteps() {
        return steps.stream().filter(step -> step.typed() && !"already".equals(step.state())).toList();
    }

    public List<Step> writtenSteps() {
        return steps.stream().filter(step -> !"already".equals(step.state())).toList();
    }

    public String intro() {
        if (writer == null) {
            return "";
        }
        int count = writtenSteps().size();
        return "Canarealm signs in as client '" + writer.clientId() + "' of realm " + writer.realm() + " and writes "
                + (count == 1 ? "this step to realm " + realm + "." : "these " + count + " steps to realm " + realm
                        + ", in this order.")
                + " Right before the first write it checks " + (count == 1 ? "it" : "every step") + " against Keycloak"
                + " again" + (count == 1 ? "" : ", and it stops at the first step that fails") + ". Then it checks the"
                + " realm" + (canary ? " and runs the token canary." : ".");
    }

    public String readyText() {
        int count = writtenSteps().size();
        return "Canarealm writes " + (count == 1 ? "the step above" : "the " + count + " steps above") + " to realm "
                + realm + " and then checks the realm again." + (typedNeeded() ? " You type a name to confirm." : "");
    }

    public boolean typedNeeded() {
        return realmConfirm != null || !typedSteps().isEmpty();
    }
}
