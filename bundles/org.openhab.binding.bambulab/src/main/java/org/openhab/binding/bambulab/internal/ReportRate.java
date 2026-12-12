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
package org.openhab.binding.bambulab.internal;

import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Counts the reports per minute, to find a connection that is open but crawls.
 * <p>
 * After a moment of very bad WiFi the printer's TCP stack can fall back to the smallest segments and stay there until
 * the connection is made anew. Only a fraction of the reports arrives, and late, so the connection is neither silent
 * nor lost. The reports carry no time and no running number: only their rate shows it.
 *
 * @author Nanna Agesen - Initial contribution
 */
@NonNullByDefault
class ReportRate {
    /** so many minutes in a row below the minimum before the connection is given up */
    static final int MINUTES = 5;

    private final AtomicInteger reports = new AtomicInteger();
    private final AtomicInteger lowMinutes = new AtomicInteger();

    void reset() {
        reports.set(0);
        lowMinutes.set(0);
    }

    void report() {
        reports.incrementAndGet();
    }

    /**
     * Closes the current minute; to be called once a minute.
     *
     * @return true when this was the {@link #MINUTES}th minute in a row with fewer reports than the minimum
     */
    boolean minuteEnded(int minimum) {
        if (reports.getAndSet(0) >= minimum) {
            lowMinutes.set(0);
            return false;
        }
        return lowMinutes.incrementAndGet() >= MINUTES;
    }
}
