// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.realms;

import com.canarealm.app.storage.UiRows.ChangeSummary;
import com.canarealm.app.storage.UiRows.CheckRun;
import com.canarealm.app.storage.UiRows.ProblemCounts;
import com.canarealm.app.web.PageContext;
import com.canarealm.app.web.ScopedRealm;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public interface RealmOverviewSource {

    Overview overview(String sort);

    PageContext.Realms switcher(ScopedRealm realm, String path, boolean listPage, String kept,
            Map<Long, ProblemCounts> open, String notWatched);

    List<OtherRealm> otherRealms(String current);

    record Line(String rowId, String name, String href, boolean first, int rank, String badge, String style,
            String accessLine, ProblemCounts counts, String problemsHref, CheckRun lastCheck, String checkLine,
            ChangeSummary lastChange, String canary, String canaryStyle) {

        public String problemsText() {
            List<String> parts = new ArrayList<>();
            if (counts.danger() > 0) {
                parts.add(counts.danger() + " DANGER");
            }
            if (counts.warning() > 0) {
                parts.add(counts.warning() + " WARNING");
            }
            return String.join(" · ", parts);
        }
    }

    record Overview(String title, String style, List<String> lines, List<Line> realms, int open, int danger,
            int warning, String notWatched, String sort, String serverUrl, Instant updatedAt) {
    }

    record OtherRealm(String text, String realm, String href, String after) {

        public OtherRealm(String text, String realm, String href) {
            this(text, realm, href, "");
        }
    }
}
