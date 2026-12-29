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
package org.openhab.binding.jellyfin.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.UUID;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.jellyfin.internal.Constants;
import org.openhab.binding.jellyfin.internal.gen.current.model.SessionInfoDto;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.UnDefType;

/**
 * Unit tests for {@link ClientHandler} session timeout logic.
 *
 * Tests validate session timeout detection and state management
 * without requiring full openHAB framework integration.
 *
 * @author Patrik Gfeller - Initial contribution
 * @author Patrik Gfeller - Test active session user channels
 */
@NonNullByDefault
class ClientHandlerTest {

    @Test
    void testEndedSessionClearsUserChannelsWhenOffline() {
        Thing thing = mock(Thing.class);
        ThingUID uid = new ThingUID("jellyfin:client:server:device");
        when(thing.getUID()).thenReturn(uid);
        when(thing.getStatus()).thenReturn(ThingStatus.ONLINE);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.isChannelLinked(any(ChannelUID.class))).thenReturn(true);
        ClientHandler handler = new ClientHandler(thing);
        handler.setCallback(callback);

        UUID userId = UUID.fromString("11111111-2222-3333-4444-555555555555");
        SessionInfoDto session = new SessionInfoDto();
        session.setUserName("John");
        session.setUserId(userId);
        handler.onSessionUpdate(session);
        verify(callback).stateUpdated(new ChannelUID(uid, Constants.USER_CHANNEL), new StringType("John"));
        verify(callback).stateUpdated(new ChannelUID(uid, Constants.USER_ID_CHANNEL), new StringType(userId.toString()));

        when(thing.getStatus()).thenReturn(ThingStatus.OFFLINE);
        handler.onSessionUpdate(null);

        verify(callback).stateUpdated(new ChannelUID(uid, Constants.USER_CHANNEL), UnDefType.NULL);
        verify(callback).stateUpdated(new ChannelUID(uid, Constants.USER_ID_CHANNEL), UnDefType.NULL);
    }

    @Test
    void testGetCurrentSessionInitiallyNull() {
        ClientHandler handler = new ClientHandler(mock(org.openhab.core.thing.Thing.class));
        assertNull(handler.getCurrentSession());
    }

    @Test
    void testHandlerCreation() {
        ClientHandler handler = new ClientHandler(mock(org.openhab.core.thing.Thing.class));
        assertNotNull(handler);
        assertNull(handler.getCurrentSession());
    }

    /**
     * Test that session update sets the current session.
     */
    @Test
    void testSessionUpdateSetsCurrentSession() throws Exception {
        ClientHandler handler = new ClientHandler(mock(org.openhab.core.thing.Thing.class));

        SessionInfoDto session = new SessionInfoDto();
        session.setId("session-1");
        session.setDeviceId("device1");

        handler.onSessionUpdate(session);

        assertNotNull(handler.getCurrentSession());
        assertEquals("session-1", handler.getCurrentSession().getId());
    }

    /**
     * Test that null session update clears the current session.
     */
    @Test
    void testNullSessionUpdateClearsSession() throws Exception {
        ClientHandler handler = new ClientHandler(mock(org.openhab.core.thing.Thing.class));

        // First set a session
        SessionInfoDto session = new SessionInfoDto();
        session.setId("session-1");
        handler.onSessionUpdate(session);
        assertNotNull(handler.getCurrentSession());

        // Then clear it with null
        handler.onSessionUpdate(null);
        assertNull(handler.getCurrentSession());
    }

    /**
     * Test that session update immediately makes handler consider session active.
     * This verifies the observable behavior (session availability) rather than
     * internal timestamp state. The actual timeout detection (60s) is validated
     * by the scheduled checkSessionTimeout() monitor task in integration tests.
     */
    @Test
    void testSessionUpdateMakesSessionAvailable() {
        ClientHandler handler = new ClientHandler(mock(org.openhab.core.thing.Thing.class));

        SessionInfoDto session = new SessionInfoDto();
        session.setId("session-1");

        // Verify no session initially
        assertNull(handler.getCurrentSession());

        // Update session
        handler.onSessionUpdate(session);

        // Verify session is now available (not timed out)
        assertNotNull(handler.getCurrentSession());
        assertEquals("session-1", handler.getCurrentSession().getId());
    }
}
