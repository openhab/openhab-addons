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
package org.openhab.binding.boschshc.internal.services.dto;

import org.openhab.core.library.types.OnOffType;

/**
 * Bosch-specific state that is serialized as either <code>ON</code> or <code>OFF</code>.
 * 
 * @author David Pace - Initial contribution
 */
public enum OnOffState {
    ON,
    OFF;

    public OnOffType toOnOffCommand() {
        return this == ON ? OnOffType.ON : OnOffType.OFF;
    }

    public static OnOffState fromOnOffCommand(OnOffType onOffCommand) {
        return onOffCommand == OnOffType.ON ? ON : OFF;
    }
}
