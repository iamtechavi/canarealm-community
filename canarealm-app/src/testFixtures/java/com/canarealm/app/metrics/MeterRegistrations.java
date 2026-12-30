// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.metrics;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.slf4j.LoggerFactory;

public final class MeterRegistrations {

    private static final String REGISTRY_LOGGER = "io.micrometer.core.instrument.MeterRegistry";

    private MeterRegistrations() {
    }

    public static List<String> repeated(Runnable work) {
        Logger logger = (Logger) LoggerFactory.getLogger(REGISTRY_LOGGER);
        Level level = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            work.run();
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(level);
            appender.stop();
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(message -> message.contains("has been already registered")).toList();
    }
}
