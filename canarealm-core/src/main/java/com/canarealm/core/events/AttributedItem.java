// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.events;

import com.canarealm.core.describe.ChangeItem;
import java.util.List;

public record AttributedItem(int seq, ChangeItem item, WhoStatus who, List<AdminEvent> events, List<String> whoLines) {

    public AttributedItem {
        events = List.copyOf(events);
        whoLines = List.copyOf(whoLines);
    }
}
