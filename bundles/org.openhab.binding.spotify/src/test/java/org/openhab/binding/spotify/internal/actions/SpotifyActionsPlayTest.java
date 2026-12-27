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
package org.openhab.binding.spotify.internal.actions;

import static org.mockito.Mockito.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.spotify.internal.api.SpotifyApi;
import org.openhab.binding.spotify.internal.handler.SpotifyBridgeHandler;

/**
 * Tests that the static play overloads of {@link SpotifyActions} pass offset and position through unchanged.
 *
 * @author Thomas Lauterbach - Initial contribution
 */
@NonNullByDefault
public class SpotifyActionsPlayTest {

    private static final String CONTEXT_URI = "spotify:playlist:37i9dQZF1DXcBWIGoYBM5M";

    private final SpotifyApi api = mock(SpotifyApi.class);
    // Created as a mock calling real methods so the test does not depend on the constructor signature
    private final SpotifyActions actions = mock(SpotifyActions.class, CALLS_REAL_METHODS);

    @BeforeEach
    public void setUp() {
        SpotifyBridgeHandler handler = mock(SpotifyBridgeHandler.class);
        when(handler.getSpotifyApi()).thenReturn(api);
        actions.setThingHandler(handler);
    }

    @Test
    public void playWithOffsetAndPosition() {
        SpotifyActions.play(actions, CONTEXT_URI, 3, 45000);

        verify(api).playTrack("", CONTEXT_URI, 3, 45000);
    }

    @Test
    public void playOnDeviceWithOffsetAndPosition() {
        SpotifyActions.play(actions, CONTEXT_URI, "device1", 3, 45000);

        verify(api).playTrack("device1", CONTEXT_URI, 3, 45000);
    }
}
