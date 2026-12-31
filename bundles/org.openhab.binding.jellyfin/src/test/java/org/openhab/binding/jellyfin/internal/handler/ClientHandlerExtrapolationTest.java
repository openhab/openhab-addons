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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.jellyfin.internal.Constants;
import org.openhab.binding.jellyfin.internal.gen.current.model.BaseItemDto;
import org.openhab.binding.jellyfin.internal.gen.current.model.PlayerStateInfo;
import org.openhab.binding.jellyfin.internal.gen.current.model.SessionInfoDto;
import org.openhab.binding.jellyfin.internal.util.extrapolation.PlaybackExtrapolator;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.State;

/**
 * Unit tests for {@link PlaybackExtrapolator}.
 *
 * <p>
 * Tests exercise the per-second tick increment logic that was formerly embedded in
 * {@code ClientHandler}. Using the extracted class directly removes the need for reflection
 * and anonymous-subclass workarounds.
 *
 * @author Patrik Gfeller - Initial contribution
 * @author Leo Siepel - Time quantity regression tests
 * @author Patrik Gfeller - Deterministic timestamp refresher test
 */
@NonNullByDefault
class ClientHandlerExtrapolationTest {

    private @NonNullByDefault({}) ScheduledExecutorService exec;
    private @NonNullByDefault({}) PlaybackExtrapolator extrapolator;

    private final AtomicLong refreshCount = new AtomicLong();
    private final AtomicReference<String> lastChannelUpdated = new AtomicReference<>("");
    private final AtomicBoolean percentageChannelUpdated = new AtomicBoolean();

    @BeforeEach
    void setUp() {
        exec = mock(ScheduledExecutorService.class);
        percentageChannelUpdated.set(false);
        extrapolator = new PlaybackExtrapolator(
                // linked-channel checker: all channels linked
                channelId -> true,
                // state updater: record which channel was last updated and track percentage
                (channelId, state) -> {
                    lastChannelUpdated.set(channelId);
                    if (Constants.PLAYING_ITEM_PERCENTAGE_CHANNEL.equals(channelId)) {
                        percentageChannelUpdated.set(true);
                    }
                },
                // timestamp refresher
                refreshCount::incrementAndGet, exec);
    }

    @AfterEach
    void tearDown() {
        extrapolator.dispose();
        exec.shutdownNow();
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void testExtrapolationPublishesTimeQuantities(boolean runtimeKnown) {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        Map<String, State> states = new HashMap<>();
        PlaybackExtrapolator extrapolation = new PlaybackExtrapolator(channel -> true, states::put, () -> {
        }, scheduler);
        SessionInfoDto session = buildPlayingSession(0L, 100_000_000L);
        if (!runtimeKnown) {
            session.setNowPlayingItem(new BaseItemDto());
        }
        try {
            extrapolation.start(session);
            ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).scheduleWithFixedDelay(tick.capture(), eq(1L), eq(1L), eq(TimeUnit.SECONDS));

            tick.getValue().run();

            QuantityType<?> state = assertInstanceOf(QuantityType.class,
                    states.get(Constants.PLAYING_ITEM_SECOND_CHANNEL));
            assertEquals(new QuantityType<>(1, Units.SECOND), state);
            assertEquals("00:00:01", state.format("%1$tT"));
        } finally {
            extrapolation.dispose();
        }
    }

    @Test
    void testExtrapolationIncrementsPositionTicks() {
        SessionInfoDto session = buildPlayingSession(0L, 100_000_000L);

        extrapolator.start(session);
        ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
        verify(exec).scheduleWithFixedDelay(tick.capture(), eq(1L), eq(1L), eq(TimeUnit.SECONDS));
        tick.getValue().run();

        long pos = extrapolator.getExtrapolatedPositionTicks();
        assertEquals(10_000_000L, pos, "Position should have advanced by one tick (10_000_000) after ~1 s");
    }

    @Test
    void testExtrapolationDoesNotStartWhenPaused() {
        SessionInfoDto session = buildSession(0L, 100_000_000L, true);

        extrapolator.start(session);

        verify(exec, never()).scheduleWithFixedDelay(any(Runnable.class), anyLong(), anyLong(), any(TimeUnit.class));
        assertEquals(-1L, extrapolator.getExtrapolatedPositionTicks(),
                "Extrapolation must not start when session is paused");
    }

    @Test
    void testExtrapolationDoesNotStartWithoutPlayingItem() {
        SessionInfoDto session = new SessionInfoDto();
        session.setId("sess-no-item");
        PlayerStateInfo playState = new PlayerStateInfo();
        playState.setIsPaused(false);
        playState.setPositionTicks(0L);
        session.setPlayState(playState);
        // NowPlayingItem deliberately not set

        extrapolator.start(session);

        verify(exec, never()).scheduleWithFixedDelay(any(Runnable.class), anyLong(), anyLong(), any(TimeUnit.class));
        assertEquals(-1L, extrapolator.getExtrapolatedPositionTicks(),
                "Extrapolation must not start without a NowPlayingItem");
    }

    @Test
    void testStopResetsPosition() {
        SessionInfoDto session = buildPlayingSession(0L, 100_000_000L);

        extrapolator.start(session);
        ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
        verify(exec).scheduleWithFixedDelay(tick.capture(), eq(1L), eq(1L), eq(TimeUnit.SECONDS));
        tick.getValue().run();

        assertTrue(extrapolator.getExtrapolatedPositionTicks() > 0);

        extrapolator.stop();

        assertEquals(-1L, extrapolator.getExtrapolatedPositionTicks(), "stop() must reset position to -1");
    }

    @Test
    void testTimestampRefresherIsCalledEachTick() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        PlaybackExtrapolator extrapolation = new PlaybackExtrapolator(channel -> true, (channel, state) -> {
        }, refreshCount::incrementAndGet, scheduler);
        SessionInfoDto session = buildPlayingSession(0L, 100_000_000L);

        try {
            extrapolation.start(session);
            ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).scheduleWithFixedDelay(tick.capture(), eq(1L), eq(1L), eq(TimeUnit.SECONDS));

            tick.getValue().run();
            tick.getValue().run();

            assertEquals(2, refreshCount.get(), "Timestamp refresher should be called once per tick");
        } finally {
            extrapolation.dispose();
        }
    }

    @Test
    void testPercentageChannelIsUpdated() {
        SessionInfoDto session = buildPlayingSession(0L, 100_000_000L);

        extrapolator.start(session);
        ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
        verify(exec).scheduleWithFixedDelay(tick.capture(), eq(1L), eq(1L), eq(TimeUnit.SECONDS));
        tick.getValue().run();

        assertTrue(percentageChannelUpdated.get(), "Percentage channel should be updated when runtime is known");
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static SessionInfoDto buildPlayingSession(long positionTicks, long runTimeTicks) {
        return buildSession(positionTicks, runTimeTicks, false);
    }

    private static SessionInfoDto buildSession(long positionTicks, long runTimeTicks, boolean paused) {
        SessionInfoDto session = new SessionInfoDto();
        session.setId("sess-test");

        PlayerStateInfo playState = new PlayerStateInfo();
        playState.setIsPaused(paused);
        playState.setPositionTicks(positionTicks);
        session.setPlayState(playState);

        BaseItemDto item = new BaseItemDto();
        item.setRunTimeTicks(runTimeTicks);
        session.setNowPlayingItem(item);

        return session;
    }
}
