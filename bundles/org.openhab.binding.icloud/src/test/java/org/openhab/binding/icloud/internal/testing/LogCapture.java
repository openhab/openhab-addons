/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */

package org.openhab.binding.icloud.internal.testing;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Captures the log events of a logger at TRACE level for the duration of a test. Close it to restore the logger.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public final class LogCapture implements AutoCloseable {

    private final ch.qos.logback.classic.Logger logger; // NOPMD UseSLF4J: reading log events needs the logback appender
                                                        // API
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final @Nullable Level previousLevel;

    public LogCapture(String loggerName) {
        logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(loggerName); // NOPMD UseSLF4J: see above
        previousLevel = logger.getLevel();
        logger.setLevel(Level.TRACE);
        appender.start();
        logger.addAppender(appender);
    }

    /** @return all formatted messages, one per line */
    public String text() {
        return messages().stream().collect(Collectors.joining("\n"));
    }

    public List<String> messages() {
        return events().stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** @return the formatted messages of the DEBUG events */
    public List<String> debugMessages() {
        return events().stream().filter(e -> e.getLevel() == Level.DEBUG).map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    /** @return the formatted messages of the TRACE events */
    public List<String> traceMessages() {
        return events().stream().filter(e -> e.getLevel() == Level.TRACE).map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    /**
     * Copies the events under the appender's lock: logback appends under it, possibly from handler threads that are
     * still running while the test reads.
     */
    private List<ILoggingEvent> events() {
        synchronized (appender) {
            return new ArrayList<>(appender.list);
        }
    }

    @Override
    public void close() {
        logger.detachAppender(appender);
        logger.setLevel(previousLevel);
    }
}
