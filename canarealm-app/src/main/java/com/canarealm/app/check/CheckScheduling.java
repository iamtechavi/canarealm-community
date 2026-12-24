// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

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

    private final CheckRunner runner;
    private final KeycloakTarget target;
    private final SchedulerProperties properties;

    public CheckScheduling(CheckRunner runner, KeycloakTarget target, SchedulerProperties properties) {
        this.runner = runner;
        this.target = target;
        this.properties = properties;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedRateTask(new FixedRateTask(runner, target.checkInterval(), properties.initialDelay()));
        log.info("Checks of realm '{}' run every {}, the first one {} after startup",
                target.realm(), target.checkInterval(), properties.initialDelay());
    }
}
