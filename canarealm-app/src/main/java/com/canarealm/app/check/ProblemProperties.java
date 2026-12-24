// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import java.util.List;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("canarealm.problems")
public record ProblemProperties(List<Long> accepted) {

    public ProblemProperties {
        accepted = accepted == null ? List.of() : accepted.stream().filter(Objects::nonNull).distinct().toList();
    }
}
