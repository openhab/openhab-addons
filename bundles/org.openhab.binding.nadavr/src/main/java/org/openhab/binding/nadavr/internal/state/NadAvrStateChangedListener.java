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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.types.State;

/**
 * The {@link NadAvrStateChangedListener} is told about channel state changes.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public interface NadAvrStateChangedListener {
    /**
     * A channel has a new state.
     */
    void stateChanged(String channelID, State state);
}
