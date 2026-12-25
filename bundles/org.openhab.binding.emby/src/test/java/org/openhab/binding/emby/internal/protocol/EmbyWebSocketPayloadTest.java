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
package org.openhab.binding.emby.internal.protocol;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.emby.internal.model.EmbyPlayStateModel;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

/**
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class EmbyWebSocketPayloadTest {

    private final Gson gson = new Gson();

    @Test
    public void serverRestartingIsNotASessionList() {
        JsonObject json = EmbyWebSocketPayload
                .parseObject("{\"MessageType\":\"ServerRestarting\",\"MessageId\":\"abc\",\"Data\":\"\"}");
        assertThat(EmbyWebSocketPayload.messageType(json), is("ServerRestarting"));
        assertThat(EmbyWebSocketPayload.parseSessions(json, gson), is(nullValue()));
    }

    @Test
    public void keepAliveIsNotASessionList() {
        JsonObject json = EmbyWebSocketPayload.parseObject("{\"MessageType\":\"KeepAlive\"}");
        assertThat(EmbyWebSocketPayload.parseSessions(json, gson), is(nullValue()));
    }

    @Test
    public void sessionsWithEmptyArrayYieldsEmptyList() {
        JsonObject json = EmbyWebSocketPayload.parseObject("{\"MessageType\":\"Sessions\",\"Data\":[]}");
        List<EmbyPlayStateModel> sessions = EmbyWebSocketPayload.parseSessions(json, gson);
        assertNotNull(sessions);
        assertThat(sessions, is(empty()));
    }

    @Test
    public void sessionsArrayParsesDeviceId() {
        JsonObject json = EmbyWebSocketPayload.parseObject(
                "{\"MessageType\":\"Sessions\",\"Data\":[{\"DeviceName\":\"Nook TV\",\"DeviceId\":\"abc-def\",\"Id\":\"sess1\"}]}");
        List<EmbyPlayStateModel> sessions = EmbyWebSocketPayload.parseSessions(json, gson);
        assertNotNull(sessions);
        assertThat(sessions.size(), is(1));
        assertThat(sessions.get(0).getDeviceName(), is("Nook TV"));
    }
}
