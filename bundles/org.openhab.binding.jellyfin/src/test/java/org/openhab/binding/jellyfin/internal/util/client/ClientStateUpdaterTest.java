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
package org.openhab.binding.jellyfin.internal.util.client;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.binding.jellyfin.internal.Constants;
import org.openhab.binding.jellyfin.internal.gen.current.model.BaseItemDto;
import org.openhab.binding.jellyfin.internal.gen.current.model.BaseItemKind;
import org.openhab.binding.jellyfin.internal.gen.current.model.PlayerStateInfo;
import org.openhab.binding.jellyfin.internal.gen.current.model.RepeatMode;
import org.openhab.binding.jellyfin.internal.gen.current.model.SessionInfoDto;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * Tests for {@link ClientStateUpdater}.
 *
 * Verifies channel state calculations from session data including metadata mapping,
 * playback state, position/duration conversions, and null/blank value handling.
 *
 * @author Patrik Gfeller - Initial contribution
 * @author Leo Siepel - Time quantity regression tests
 * @author Patrik Gfeller - Test active session user channels
 */
@SuppressWarnings("checkstyle:MethodName")
@NonNullByDefault
class ClientStateUpdaterTest {

    @Test
    void calculateChannelStatesReturnsNullStatesWhenSessionMissing() {
        Map<String, State> states = ClientStateUpdater.calculateChannelStates(null);

        assertEquals(20, states.size());
        states.forEach((id, state) -> assertEquals(UnDefType.NULL, state, "Expected NULL for channel " + id));
    }

    @Test
    void calculateChannelStatesUpdatesSessionUserWithoutPlayback() {
        UUID userId = UUID.fromString("11111111-2222-3333-4444-555555555555");
        SessionInfoDto session = new SessionInfoDto();
        session.setUserName("John");
        session.setUserId(userId);

        Map<String, State> states = ClientStateUpdater.calculateChannelStates(session);
        assertEquals(new StringType("John"), states.get(Constants.USER_CHANNEL));
        assertEquals(new StringType(userId.toString()), states.get(Constants.USER_ID_CHANNEL));

        session.setUserName("Jane");
        session.setUserId(null);
        states = ClientStateUpdater.calculateChannelStates(session);
        assertEquals(new StringType("Jane"), states.get(Constants.USER_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.USER_ID_CHANNEL));

        session.setUserName(" ");
        assertEquals(UnDefType.NULL, ClientStateUpdater.calculateChannelStates(session).get(Constants.USER_CHANNEL));
    }

    @Test
    void calculateChannelStatesPopulatesMetadataAndPlayback() {
        BaseItemDto playingItem = new BaseItemDto();
        playingItem.setId(UUID.fromString("11111111-1111-1111-1111-111111111111"));
        playingItem.setName("Pilot");
        playingItem.setSeriesName("My Show");
        playingItem.setSeasonName("Season One");
        playingItem.setParentIndexNumber(2);
        playingItem.setIndexNumber(5);
        playingItem.setGenres(Arrays.asList("Action", "Drama"));
        playingItem.setType(BaseItemKind.EPISODE);
        playingItem.setRunTimeTicks(30_000_000L);

        PlayerStateInfo playState = new PlayerStateInfo();
        playState.setIsPaused(false);
        playState.setPositionTicks(15_000_000L);

        SessionInfoDto session = new SessionInfoDto();
        session.setId("session-1");
        session.setNowPlayingItem(playingItem);
        session.setPlayState(playState);

        Map<String, State> states = ClientStateUpdater.calculateChannelStates(session);

        assertEquals(PlayPauseType.PLAY, states.get(Constants.MEDIA_CONTROL_CHANNEL));
        assertEquals(new PercentType(50), states.get(Constants.PLAYING_ITEM_PERCENTAGE_CHANNEL));
        assertEquals(new QuantityType<>(2, Units.SECOND), states.get(Constants.PLAYING_ITEM_SECOND_CHANNEL));
        assertEquals(new QuantityType<>(3, Units.SECOND), states.get(Constants.PLAYING_ITEM_TOTAL_SECOND_CHANNEL));
        assertEquals(new StringType(playingItem.getId().toString()), states.get(Constants.PLAYING_ITEM_ID_CHANNEL));
        assertEquals(new StringType("Pilot"), states.get(Constants.PLAYING_ITEM_NAME_CHANNEL));
        assertEquals(new StringType("My Show"), states.get(Constants.PLAYING_ITEM_SERIES_NAME_CHANNEL));
        assertEquals(new StringType("Season One"), states.get(Constants.PLAYING_ITEM_SEASON_NAME_CHANNEL));
        assertEquals(new DecimalType(2), states.get(Constants.PLAYING_ITEM_SEASON_CHANNEL));
        assertEquals(new DecimalType(5), states.get(Constants.PLAYING_ITEM_EPISODE_CHANNEL));
        assertEquals(new StringType("Action, Drama"), states.get(Constants.PLAYING_ITEM_GENRES_CHANNEL));
        assertEquals(new StringType(BaseItemKind.EPISODE.toString()), states.get(Constants.PLAYING_ITEM_TYPE_CHANNEL));
    }

    @ParameterizedTest
    @CsvSource({ "0, 0, 00:00:00", "15000000, 2, 00:00:02", "36610000000, 3661, 01:01:01" })
    void calculateChannelStatesFormatsTimeQuantities(long ticks, long seconds, String formatted) {
        BaseItemDto playingItem = new BaseItemDto();
        playingItem.setRunTimeTicks(ticks);
        PlayerStateInfo playState = new PlayerStateInfo();
        playState.setPositionTicks(ticks);
        SessionInfoDto session = new SessionInfoDto();
        session.setNowPlayingItem(playingItem);
        session.setPlayState(playState);

        Map<String, State> states = ClientStateUpdater.calculateChannelStates(session);

        for (String channel : new String[] { Constants.PLAYING_ITEM_SECOND_CHANNEL,
                Constants.PLAYING_ITEM_TOTAL_SECOND_CHANNEL }) {
            QuantityType<?> state = assertInstanceOf(QuantityType.class, states.get(channel));
            assertEquals(new QuantityType<>(seconds, Units.SECOND), state);
            assertEquals(formatted, state.format("%1$tT"));
        }
    }

    @Test
    void calculateChannelStatesHandlesPauseAndBlankValues() {
        BaseItemDto playingItem = new BaseItemDto();
        playingItem.setName("");
        playingItem.setSeriesName("");
        playingItem.setSeasonName("");
        playingItem.setGenres(Arrays.asList());

        PlayerStateInfo playState = new PlayerStateInfo();
        playState.setIsPaused(true);
        playState.setPositionTicks(null);

        SessionInfoDto session = new SessionInfoDto();
        session.setNowPlayingItem(playingItem);
        session.setPlayState(playState);

        Map<String, State> states = ClientStateUpdater.calculateChannelStates(session);

        assertEquals(PlayPauseType.PAUSE, states.get(Constants.MEDIA_CONTROL_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.PLAYING_ITEM_PERCENTAGE_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.PLAYING_ITEM_SECOND_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.PLAYING_ITEM_TOTAL_SECOND_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.PLAYING_ITEM_ID_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.PLAYING_ITEM_NAME_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.PLAYING_ITEM_SERIES_NAME_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.PLAYING_ITEM_SEASON_NAME_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.PLAYING_ITEM_SEASON_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.PLAYING_ITEM_EPISODE_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.PLAYING_ITEM_GENRES_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.PLAYING_ITEM_TYPE_CHANNEL));
    }

    // --- Regression tests: extended media control channels (audio/subtitle/repeat) ---

    /**
     * Regression: audio-track, subtitle, and repeat channels were not updated during
     * active sessions — only cleared when session ended. Verify they reflect PlayState.
     */
    @Test
    void calculateChannelStates_activeSession_audioAndSubtitleAndRepeatPopulated() {
        PlayerStateInfo playState = new PlayerStateInfo();
        playState.setIsPaused(false);
        playState.setPositionTicks(10_000_000L);
        playState.setAudioStreamIndex(2);
        playState.setSubtitleStreamIndex(1);
        playState.setRepeatMode(RepeatMode.REPEAT_ALL);

        BaseItemDto playingItem = new BaseItemDto();
        playingItem.setName("Test");
        playingItem.setRunTimeTicks(100_000_000L);

        SessionInfoDto session = new SessionInfoDto();
        session.setNowPlayingItem(playingItem);
        session.setPlayState(playState);

        Map<String, State> states = ClientStateUpdater.calculateChannelStates(session);

        assertEquals(new DecimalType(2), states.get(Constants.MEDIA_AUDIO_TRACK_CHANNEL));
        assertEquals(new DecimalType(1), states.get(Constants.MEDIA_SUBTITLE_CHANNEL));
        assertEquals(new StringType(RepeatMode.REPEAT_ALL.toString()), states.get(Constants.MEDIA_REPEAT_CHANNEL));
    }

    @Test
    void calculateChannelStates_activeSession_audioSubtitleRepeatNullWhenPlayStateAbsent() {
        BaseItemDto playingItem = new BaseItemDto();
        playingItem.setName("Test");

        SessionInfoDto session = new SessionInfoDto();
        session.setNowPlayingItem(playingItem);
        session.setPlayState(null);

        Map<String, State> states = ClientStateUpdater.calculateChannelStates(session);

        assertEquals(UnDefType.NULL, states.get(Constants.MEDIA_AUDIO_TRACK_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.MEDIA_SUBTITLE_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.MEDIA_REPEAT_CHANNEL));
    }

    @Test
    void calculateChannelStates_audioSubtitleRepeatNullIndices_producesNull() {
        PlayerStateInfo playState = new PlayerStateInfo();
        playState.setAudioStreamIndex(null);
        playState.setSubtitleStreamIndex(null);
        playState.setRepeatMode(null);

        SessionInfoDto session = new SessionInfoDto();
        session.setPlayState(playState);

        Map<String, State> states = ClientStateUpdater.calculateChannelStates(session);

        assertEquals(UnDefType.NULL, states.get(Constants.MEDIA_AUDIO_TRACK_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.MEDIA_SUBTITLE_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.MEDIA_REPEAT_CHANNEL));
    }

    @Test
    void calculateChannelStates_shuffleAndQualityAlwaysNull() {
        // Shuffle and quality are write-only; they must always be NULL regardless of session data
        PlayerStateInfo playState = new PlayerStateInfo();
        playState.setAudioStreamIndex(1);

        BaseItemDto playingItem = new BaseItemDto();
        playingItem.setName("Test");

        SessionInfoDto session = new SessionInfoDto();
        session.setNowPlayingItem(playingItem);
        session.setPlayState(playState);

        Map<String, State> states = ClientStateUpdater.calculateChannelStates(session);

        assertEquals(UnDefType.NULL, states.get(Constants.MEDIA_SHUFFLE_CHANNEL));
        assertEquals(UnDefType.NULL, states.get(Constants.MEDIA_QUALITY_CHANNEL));
    }
}
