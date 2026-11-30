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
package org.openhab.binding.nadavr.internal.state;

import java.util.Arrays;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.nadavr.internal.nadcp.NadCommand.DefaultSourceNames;

/**
 * The {@link NadAvrInputSourceList} holds the input source names of one receiver. They start as "Source01" to
 * "Source10" and are replaced by the names the receiver reports.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public class NadAvrInputSourceList {

    private final String[] sourceNames = Arrays.stream(DefaultSourceNames.values()).map(Enum::name)
            .toArray(String[]::new);

    public int size() {
        return sourceNames.length;
    }

    /**
     * @param index zero-based input index
     * @return the name of the input
     */
    public synchronized String getSourceName(int index) {
        return sourceNames[index];
    }

    /**
     * Sets the name of an input. A name for an input this list does not hold is ignored.
     *
     * @param index zero-based input index
     * @param sourceName name reported by the receiver
     * @return true if the name was set
     */
    public synchronized boolean updateSourceName(int index, String sourceName) {
        if (index < 0 || index >= sourceNames.length) {
            return false;
        }
        sourceNames[index] = sourceName;
        return true;
    }
}
