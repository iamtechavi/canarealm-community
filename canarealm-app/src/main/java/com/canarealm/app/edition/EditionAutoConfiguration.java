// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.edition;

import com.canarealm.app.web.ProStatus;
import com.canarealm.app.web.ProStatusSource;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

@AutoConfiguration
public class EditionAutoConfiguration {

    static final List<String> PRO_SWITCHES = List.of("canarealm.alerts.telegram.enabled",
            "canarealm.alerts.slack.enabled", "canarealm.ui.oidc.enabled");

    static final String UNDO_WRITER = "canarealm.undo.writer.client-id";

    private static final Logger log = LoggerFactory.getLogger(EditionAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    ProStatusSource proStatusSource() {
        ProStatus status = ProStatus.notInThisBuild();
        return () -> status;
    }

    @Bean
    ApplicationListener<ApplicationReadyEvent> editionStartupLog(ProStatusSource pro, Environment environment) {
        return event -> logStartup(pro.current(), environment);
    }

    static void logStartup(ProStatus pro, Environment environment) {
        if (pro.installed()) {
            return;
        }
        log.info("Canarealm Pro features are not part of this build: no Pro module is present, so Pro settings are"
                + " ignored");
        for (String property : PRO_SWITCHES) {
            if (environment.getProperty(property, Boolean.class, false)) {
                log.warn("{} is true, but this build has no Pro module, so the setting has no effect", property);
            }
        }
        if (!environment.getProperty(UNDO_WRITER, "").isBlank()) {
            log.warn("{} is set, but this build has no Pro module, so Canarealm never uses the writer account",
                    UNDO_WRITER);
        }
    }
}
