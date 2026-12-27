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
package org.openhab.binding.ambeo.internal.api;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * A state change pushed by the soundbar through its event queue.
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
public sealed interface AmbeoEvent {

    record Volume(int volume) implements AmbeoEvent {
    }

    record Mute(boolean muted) implements AmbeoEvent {
    }

    /**
     * @param state the player state such as "playing" or "paused", or <code>null</code> if nothing is loaded
     */
    record PlayerState(@Nullable String state) implements AmbeoEvent {
    }

    record Standby(boolean standby) implements AmbeoEvent {
    }

    record Source(String sourceId) implements AmbeoEvent {
    }
}
