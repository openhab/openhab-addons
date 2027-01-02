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

package org.openhab.binding.gowa.internal.action;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.gowa.internal.handler.GoWAHandler;

/**
 * Tests {@link GoWAActions} without a handler, as happens while the Thing is being disposed.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
class GoWAActionsTest {

    @Test
    void actionsWithoutHandlerReturnNull() {
        GoWAActions actions = new GoWAActions();
        assertNull(actions.getThingHandler());
        assertNull(actions.sendMessage("491231234567", "Hello"));
        assertNull(actions.sendMessage("Hello"));
    }

    @Test
    void sendMessageWithoutRecipientUsesTheDefaultRecipient() {
        GoWAHandler handler = mock(GoWAHandler.class);
        when(handler.sendMessage(null, "Hello")).thenReturn("M1");
        GoWAActions actions = new GoWAActions();
        actions.setThingHandler(handler);

        assertEquals("M1", actions.sendMessage("Hello"));
        assertEquals("M1", GoWAActions.sendMessage(actions, "Hello"));
    }
}
