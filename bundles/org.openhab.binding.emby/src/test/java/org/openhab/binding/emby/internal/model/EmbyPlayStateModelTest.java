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
package org.openhab.binding.emby.internal.model;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.emby.internal.protocol.EmbyWebSocketPayload;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

/**
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class EmbyPlayStateModelTest {

    private final Gson gson = new Gson();

    private EmbyPlayStateModel session(String dataObject) {
        JsonObject json = EmbyWebSocketPayload
                .parseObject("{\"MessageType\":\"Sessions\",\"Data\":[" + dataObject + "]}");
        List<EmbyPlayStateModel> sessions = EmbyWebSocketPayload.parseSessions(json, gson);
        assertNotNull(sessions);
        assertThat(sessions.size(), is(1));
        return sessions.get(0);
    }

    @Test
    public void movieUsesNameForTitleAndShowTitle() {
        EmbyPlayStateModel play = session(
                "{\"NowPlayingItem\":{\"Name\":\"Christmas Vacation\",\"Type\":\"Movie\",\"Id\":\"30216\"}}");
        assertThat(play.getNowPlayingName(), is("Christmas Vacation"));
        assertThat(play.getShowTitle(), is("Christmas Vacation"));
        assertThat(play.isStopped(), is(false));
    }

    @Test
    public void episodeSplitsTitleAndSeriesName() {
        EmbyPlayStateModel play = session(
                "{\"NowPlayingItem\":{\"Name\":\"The One With the Embryos\",\"SeriesName\":\"Friends\",\"Type\":\"Episode\",\"Id\":\"ep1\",\"SeasonId\":\"s3\"}}");
        assertThat(play.getNowPlayingName(), is("The One With the Embryos"));
        assertThat(play.getShowTitle(), is("Friends"));
        assertThat(play.isStopped(), is(false));
    }

    @Test
    public void idleSessionIsStopped() {
        EmbyPlayStateModel play = session("{\"DeviceName\":\"Nook TV\",\"PlayState\":{\"IsPaused\":false}}");
        assertThat(play.isStopped(), is(true));
        assertThat(play.getNowPlayingName(), is(""));
        assertThat(play.getShowTitle(), is(""));
        assertThat(play.getEmbyPlayStatePausedState(), is(false));
    }

    @Test
    public void pausedWithItemIsNotStopped() {
        EmbyPlayStateModel play = session(
                "{\"PlayState\":{\"IsPaused\":true},\"NowPlayingItem\":{\"Name\":\"Christmas Vacation\",\"Type\":\"Movie\"}}");
        assertThat(play.getEmbyPlayStatePausedState(), is(true));
        assertThat(play.isStopped(), is(false));
        assertThat(play.getNowPlayingName(), is("Christmas Vacation"));
    }
}
