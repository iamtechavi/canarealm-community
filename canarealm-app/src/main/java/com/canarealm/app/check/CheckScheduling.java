// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import com.canarealm.app.realms.RealmSettings;
import com.canarealm.core.config.KeycloakTarget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedRateTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnBooleanProperty(name = "canarealm.scheduler.enabled", matchIfMissing = true)
public class CheckScheduling implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(CheckScheduling.class);

    private final RealmChecks checks;
    private final WatchedRealms realms;
    private final SchedulerProperties properties;

    public CheckScheduling(RealmChecks checks, WatchedRealms realms, SchedulerProperties properties) {
        this.checks = checks;
        this.realms = realms;
        this.properties = properties;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        KeycloakTarget target = realms.primaryTarget();
        registrar.addFixedRateTask(new FixedRateTask(checks, target.checkInterval(), properties.initialDelay()));
        RealmSettings settings = realms.settings();
        if (!settings.several() || realms.refusal().isPresent()) {
            log.info("Checks of realm '{}' run every {}, the first one {} after startup",
                    target.realm(), target.checkInterval(), properties.initialDelay());
            return;
        }
        String which = settings.allRealms() ? "all watched realms" : settings.listed().size() + " realms ("
                + WatchedRealms.quoted(settings.listed()) + ")";
        log.info("Checks of {} run every {}, the first round {} after startup, {}", which, target.checkInterval(),
                properties.initialDelay(), properties.parallelChecks() == 1 ? "one realm after another"
                        : "at most " + properties.parallelChecks() + " realms at a time");
    }
}
