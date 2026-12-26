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
package org.openhab.voice.glinerhli.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * A command of a few words, e.g. "lights off", that applies to all matching items in the speaker's location.
 *
 * @param intent the action. {@link Intent#TOGGLE} switches the items off if any is on, otherwise on.
 * @param device word naming the items, or {@code null} if the intent alone selects them, e.g. players for "pause"
 * @param value the value to set, e.g. "30%" for "lights 30%", or {@code null} if the intent takes none
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record ShortCommand(Intent intent, @Nullable String device, @Nullable String value) {

    public ShortCommand(Intent intent, @Nullable String device) {
        this(intent, device, null);
    }
}
