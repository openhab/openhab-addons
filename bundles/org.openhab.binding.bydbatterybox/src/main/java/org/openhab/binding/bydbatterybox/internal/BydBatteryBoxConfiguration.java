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
package org.openhab.binding.bydbatterybox.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link BydBatteryBoxConfiguration} class contains fields mapping thing configuration parameters.
 *
 * @author Michael Weger - Initial contribution
 */
@NonNullByDefault
public class BydBatteryBoxConfiguration {

    public static final int MIN_REFRESH_INTERVAL = 30;
    public static final int MIN_EVENT_LOG_PAGES = 1;

    public String hostname = "";
    public int port = 8080;
    public int refreshInterval = 60;
    public int detailInterval = 600;
    public int eventLogInterval = 600;
    /**
     * Pages of 20 entries to read at most, which limits how far back a log is read. There is no upper bound, because
     * a reading stops at the end of the log anyway; a value beyond the length of the log reads the whole log.
     */
    public int eventLogPages = 5;
    /**
     * The oldest entry a history may reach, as a local date and time or one with an offset; empty for no limit. It
     * bounds a recovery in time where {@link #eventLogPages} bounds it in pages, and the recovery stops at whichever
     * of the two comes first. An entry already published is not published again when a Thing is created anew with
     * this set to the newest entry that is stored.
     */
    public String eventLogFrom = "";
    /** Read the cells beyond 128 in a second measurement pass, which needs the "DEBUG" write. */
    public boolean readExtendedCells = false;
    public int connectionTimeout = 5;
}
