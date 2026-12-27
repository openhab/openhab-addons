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
package org.openhab.binding.entsoe.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.openhab.binding.entsoe.internal.client.EntsoeClient;
import org.openhab.binding.entsoe.internal.exception.EntsoeConfigurationException;
import org.openhab.binding.entsoe.internal.exception.EntsoeResponseException;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.scheduler.CronScheduler;
import org.openhab.core.scheduler.ScheduledCompletableFuture;
import org.openhab.core.scheduler.SchedulerRunnable;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.TimeSeries;

/**
 * {@link EntsoeHandlerTest} checks retry and publishing of prices around an outage of the ENTSO-E API.
 *
 * @author Markus Storm - Initial contribution
 */
@NonNullByDefault
public class EntsoeHandlerTest {
    private static final String DAY1 = "2026-12-18T00:00Z";
    private static final String DAY2 = "2026-12-19T00:00Z";
    private static final String DAY3 = "2026-12-20T00:00Z";
    private static final String DAY4 = "2026-12-21T00:00Z";
    private static final int LAST_POSITION = 96;
    private static final String REJECTION = """
            <Acknowledgement_MarketDocument><Reason><code>999</code><text>No matching data found</text></Reason>\
            </Acknowledgement_MarketDocument>""";

    private final EntsoeClient client = mock(EntsoeClient.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private final CronScheduler cron = mock(CronScheduler.class);
    private final Clock clock = mock(Clock.class);
    private final List<Runnable> retries = new ArrayList<>();
    private final List<ScheduledFuture<?>> retryFutures = new ArrayList<>();
    private final List<String> unlockedUpdates = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        doAnswer(invocation -> {
            invocation.getArgument(0, Runnable.class).run();
            return null;
        }).when(scheduler).execute(any());
        doAnswer(invocation -> {
            ScheduledFuture<?> future = mock(ScheduledFuture.class);
            retries.add(invocation.getArgument(0));
            retryFutures.add(future);
            return future;
        }).when(scheduler).schedule(any(Runnable.class), eq(1L), eq(TimeUnit.MINUTES));
        doReturn(mock(ScheduledCompletableFuture.class)).when(cron).schedule(any(SchedulerRunnable.class), anyString());
    }

    @Test
    void lastIntervalIsStillCovered() throws Exception {
        setTime("2026-12-18T12:00:00Z");
        respond(timeSeries(DAY1, DAY2, LAST_POSITION));
        startHandler("");
        verifyPublished(1);

        setTime("2026-12-18T23:59:59Z");
        runLastRetry();
        verifyPublished(1);

        setTime("2026-12-19T00:00:00Z");
        respond(timeSeries(DAY1, DAY2, LAST_POSITION) + timeSeries(DAY2, DAY3, LAST_POSITION));
        runLastRetry();
        verifyPublished(2);
    }

    @Test
    void omittedTrailingIntervalsAreStillCovered() throws Exception {
        setTime("2026-12-18T12:00:00Z");
        respond(timeSeries(DAY1, DAY2, 40));
        startHandler("");
        verifyPublished(1);

        // before spotPricesAvailableCetHour only missing prices trigger a request
        setTime("2026-12-18T12:01:00Z");
        runLastRetry();
        verify(client, times(1)).doGetRequest(any(), anyInt());

        setTime("2026-12-18T23:00:00Z");
        runLastRetry();
        verify(client, times(2)).doGetRequest(any(), anyInt());
        verifyPublished(1);
    }

    @Test
    void omittedTrailingIntervalsArePublishedWithTargetResolution() throws Exception {
        setTime("2026-12-18T12:00:00Z");
        respond(timeSeries(DAY1, DAY2, 41));
        startHandler("PT15M");
        TimeSeries published = lastPublished(1);
        assertEquals(LAST_POSITION, published.size());
        assertEquals(Instant.parse("2026-12-18T23:45:00Z"), published.getEnd());
    }

    @Test
    void missingCurrentPeriodIsRetried() throws Exception {
        // historic and day-ahead prices are received, but nothing for the current day
        setTime("2026-12-19T14:00:00Z");
        respond(timeSeries(DAY1, DAY2, LAST_POSITION) + timeSeries(DAY3, DAY4, LAST_POSITION));
        startHandler("PT15M");
        assertEquals(1, retries.size(), "Retry expected without current prices");
        TimeSeries published = lastPublished(1);
        assertEquals(2 * LAST_POSITION, published.size());
        assertTrue(
                published.getStates().map(TimeSeries.Entry::timestamp)
                        .noneMatch(t -> !t.isBefore(Instant.parse("2026-12-19T00:00:00Z"))
                                && t.isBefore(Instant.parse("2026-12-20T00:00:00Z"))),
                "No prices expected within the gap");

        // unchanged response is not published again
        runLastRetry();
        assertEquals(2, retries.size(), "Retry expected without current prices");
        verifyPublished(1);

        respond(timeSeries(DAY1, DAY2, LAST_POSITION) + timeSeries(DAY2, DAY3, LAST_POSITION)
                + timeSeries(DAY3, DAY4, LAST_POSITION));
        runLastRetry();
        assertEquals(2, retries.size(), "No retry expected with complete prices");
        assertEquals(3 * LAST_POSITION, lastPublished(2).size());
    }

    @Test
    void updatesAreDoneUnderSessionLock() throws Exception {
        setTime("2026-12-19T14:00:00Z");
        when(client.doGetRequest(any(), anyInt())).thenThrow(new EntsoeResponseException("HTTP error 599"));
        startHandler("");
        reset(client);
        when(client.doGetRequest(any(), anyInt())).thenThrow(new EntsoeConfigurationException("Unauthorized"));
        runLastRetry();
        reset(client);
        respond(timeSeries(DAY2, DAY3, LAST_POSITION) + timeSeries(DAY3, DAY4, LAST_POSITION));
        runLastRetry();
        verifyPublished(1);
        verify(callback).channelTriggered(any(), any(), any());
        assertEquals(List.of(), unlockedUpdates, "dispose() must not be possible between session check and update");
    }

    @Test
    void failedRequestsAfterMidnightDoNotPublish() throws Exception {
        setTime("2026-12-18T14:00:00Z");
        respond(timeSeries(DAY1, DAY2, LAST_POSITION));
        startHandler("PT15M");
        verifyPublished(1);

        setTime("2026-12-19T00:00:00Z");
        when(client.doGetRequest(any(), anyInt())).thenThrow(new EntsoeResponseException("HTTP error 599"));
        runLastRetry();
        verifyPublished(1);
        assertEquals(2, retries.size(), "Retry expected after HTTP error");

        reset(client);
        respond(REJECTION);
        runLastRetry();
        verifyPublished(1);
        assertEquals(3, retries.size(), "Retry expected after rejection");

        // prices of the current day are published although the day-ahead prices are still missing
        respond(document(timeSeries(DAY2, DAY3, LAST_POSITION)));
        runLastRetry();
        ArgumentCaptor<TimeSeries> published = ArgumentCaptor.forClass(TimeSeries.class);
        verify(callback, times(2)).sendTimeSeries(any(), published.capture());
        assertEquals(Instant.parse("2026-12-19T00:00:00Z"), published.getValue().getBegin());
    }

    @Test
    void rejectionWithoutCachedPricesIsHandled() throws Exception {
        setTime("2026-12-18T12:00:00Z");
        respond(REJECTION);
        startHandler("PT15M");
        verifyPublished(0);
        assertEquals(1, retries.size(), "Retry expected after rejection");
    }

    @Test
    void cronDuringOutageReplacesPendingRetry() throws Exception {
        setTime("2026-12-19T12:59:30Z");
        when(client.doGetRequest(any(), anyInt())).thenThrow(new EntsoeResponseException("HTTP error 599"));
        EntsoeHandler handler = startHandler("");
        assertEquals(1, retries.size());

        setTime("2026-12-19T13:00:00Z");
        cronJob().run();
        assertEquals(2, retries.size());
        verify(retryFutures.get(0)).cancel(false);

        handler.dispose();
        verify(retryFutures.get(1)).cancel(true);
    }

    @Test
    void cronDuringRunningRefreshIsSkipped() throws Exception {
        setTime("2026-12-19T13:00:00Z");
        when(client.doGetRequest(any(), anyInt())).thenThrow(new EntsoeResponseException("HTTP error 599"));
        startHandler("");
        SchedulerRunnable cronJob = cronJob();

        reset(client);
        when(client.doGetRequest(any(), anyInt())).thenAnswer(invocation -> {
            cronJob.run();
            throw new EntsoeResponseException("HTTP error 599");
        });
        runLastRetry();
        verify(client, times(1)).doGetRequest(any(), anyInt());
        assertEquals(2, retries.size(), "Only one retry expected");
    }

    @Test
    void refreshFinishedAfterDisposeIsDiscarded() throws Exception {
        setTime("2026-12-19T13:00:00Z");
        when(client.doGetRequest(any(), anyInt())).thenThrow(new EntsoeResponseException("HTTP error 599"));
        EntsoeHandler handler = startHandler("");

        reset(client);
        when(client.doGetRequest(any(), anyInt())).thenAnswer(invocation -> {
            handler.dispose();
            clearInvocations(callback);
            return document(timeSeries(DAY2, DAY3, LAST_POSITION));
        });
        runLastRetry();
        verify(client, times(1)).doGetRequest(any(), anyInt());
        verify(callback, never()).statusUpdated(any(), any());
        verifyPublished(0);
        assertEquals(1, retries.size(), "No retry expected after dispose");
    }

    private EntsoeHandler startHandler(String resolution) {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("entsoe:day-ahead:test"));
        when(thing.getStatus()).thenReturn(ThingStatus.UNKNOWN);
        when(thing.getConfiguration()).thenReturn(
                new Configuration(Map.of("securityToken", "token", "area", "area", "resolution", resolution)));
        TimeZoneProvider timeZoneProvider = mock(TimeZoneProvider.class);
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneId.of("UTC"));

        try (MockedStatic<ThreadPoolManager> threadPoolManager = mockStatic(ThreadPoolManager.class)) {
            threadPoolManager.when(() -> ThreadPoolManager.getScheduledPool(anyString())).thenReturn(scheduler);
            EntsoeHandler handler = new LockCheckingHandler(thing, timeZoneProvider);
            handler.setCallback(callback);
            handler.initialize();
            return handler;
        }
    }

    private void setTime(String time) {
        when(clock.instant()).thenReturn(Instant.parse(time));
    }

    private void respond(String content) throws Exception {
        doReturn(content.startsWith("<TimeSeries>") ? document(content) : content).when(client).doGetRequest(any(),
                anyInt());
    }

    private void runLastRetry() {
        retries.getLast().run();
    }

    private SchedulerRunnable cronJob() {
        ArgumentCaptor<SchedulerRunnable> captor = ArgumentCaptor.forClass(SchedulerRunnable.class);
        verify(cron).schedule(captor.capture(), anyString());
        return captor.getValue();
    }

    private void verifyPublished(int times) {
        verify(callback, times(times)).sendTimeSeries(any(), any());
    }

    private TimeSeries lastPublished(int times) {
        ArgumentCaptor<TimeSeries> captor = ArgumentCaptor.forClass(TimeSeries.class);
        verify(callback, times(times)).sendTimeSeries(any(), captor.capture());
        return captor.getValue();
    }

    private static String document(String timeSeries) {
        return "<Publication_MarketDocument>" + timeSeries + "</Publication_MarketDocument>";
    }

    private static String timeSeries(String start, String end, int lastPosition) {
        StringBuilder points = new StringBuilder();
        for (int i = 1; i <= lastPosition; i++) {
            points.append("<Point><position>%d</position><price.amount>%d</price.amount></Point>".formatted(i, i));
        }
        return """
                <TimeSeries><currency_Unit.name>EUR</currency_Unit.name>\
                <price_Measure_Unit.name>MWH</price_Measure_Unit.name>\
                <Period><timeInterval><start>%s</start><end>%s</end></timeInterval>\
                <resolution>PT15M</resolution>%s</Period></TimeSeries>""".formatted(start, end, points);
    }

    /**
     * Records updates of a refresh which are started without holding the lock used by dispose().
     */
    private class LockCheckingHandler extends EntsoeHandler {
        LockCheckingHandler(Thing thing, TimeZoneProvider timeZoneProvider) {
            super(thing, client, timeZoneProvider, cron, clock);
        }

        private void checkLock(String update) {
            if (!Thread.holdsLock(this)) {
                unlockedUpdates.add(update);
            }
        }

        @Override
        protected void updateStatus(ThingStatus status) {
            if (status == ThingStatus.ONLINE) {
                checkLock("status " + status);
            }
            super.updateStatus(status);
        }

        @Override
        protected void updateStatus(ThingStatusDetail statusDetail, @Nullable String description) {
            checkLock("status " + statusDetail);
            super.updateStatus(statusDetail, description);
        }

        @Override
        protected void sendTimeSeries(String channelID, TimeSeries timeSeries) {
            checkLock("time series");
            super.sendTimeSeries(channelID, timeSeries);
        }

        @Override
        protected void triggerChannel(String channelID) {
            checkLock("trigger");
            super.triggerChannel(channelID);
        }
    }
}
