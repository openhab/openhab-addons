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
package org.openhab.binding.evcc.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.evcc.internal.handler.routing.MessageRouter;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelTypeRegistry;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.TimeSeries;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

/**
 * Tests for {@link EvccForecastHandler}, focused on verifying that the "scaled" forecast
 * channel applies the fixture-reported scale factor while the plain solar forecast channel
 * remains unscaled, and that neither channel is reset to UNDEF when the underlying JSON object
 * that drives channel creation does not itself contain a matching top-level key for them.
 *
 * @author Marcel Goerentz - Initial contribution
 */
@NonNullByDefault
public class EvccForecastHandlerTest {

    private final Thing thing = mock(Thing.class);
    private final ChannelTypeRegistry channelTypeRegistry = mock(ChannelTypeRegistry.class);
    private final Map<String, TimeSeries> sentTimeSeries = new HashMap<>();
    private final Map<String, List<State>> updatedStates = new HashMap<>();
    private final MessageRouter router = new MessageRouter();
    private final EvccBridgeHandler bridgeHandler = mock(EvccBridgeHandler.class);
    @Nullable
    private EvccForecastHandler handler;

    private EvccForecastHandler createHandler() {
        return new EvccForecastHandler(thing, channelTypeRegistry) {
            @Override
            public void logUnknownChannelXmlAsync(String key, String itemType) {
            }

            @Nullable
            @Override
            protected Bridge getBridge() {
                return null;
            }

            @Override
            public void updateThing(Thing thing) {
            }

            @Override
            protected boolean isLinked(ChannelUID channelUID) {
                return true;
            }

            @Override
            protected void updateState(ChannelUID channelUID, State state) {
                Objects.requireNonNull(updatedStates.computeIfAbsent(channelUID.getId(), id -> new ArrayList<>()))
                        .add(state);
            }

            @Override
            protected void sendTimeSeries(ChannelUID channelUID, TimeSeries timeSeries) {
                sentTimeSeries.put(channelUID.getId(), timeSeries);
            }
        };
    }

    @BeforeEach
    public void setup() {
        sentTimeSeries.clear();
        updatedStates.clear();
        when(thing.getUID()).thenReturn(new ThingUID("test:thing:uid"));
        when(thing.getProperties()).thenReturn(Map.of("type", "forecast"));
        // The "forecast-solar" and "forecast-scaled" channels already exist on the Thing (as they
        // would after the first full-state update) but are never literal keys of the "solar" JSON
        // object passed to createChannelsAndSetStatesFromApiResponse, since their values are derived
        // from the forecast TimeSeries instead.
        when(thing.getChannels()).thenReturn(new ArrayList<>(List.of(
                ChannelBuilder.create(new ChannelUID("test:thing:uid:forecast-solar"))
                        .withAcceptedItemType("Number:Energy").build(),
                ChannelBuilder.create(new ChannelUID("test:thing:uid:forecast-scaled"))
                        .withAcceptedItemType("Number:Energy").build(),
                ChannelBuilder.create(new ChannelUID("test:thing:uid:forecast-scale")).withAcceptedItemType("Number")
                        .build(),
                ChannelBuilder.create(new ChannelUID("test:thing:uid:forecast-today"))
                        .withAcceptedItemType("Number:Energy").build(),
                ChannelBuilder.create(new ChannelUID("test:thing:uid:forecast-tomorrow"))
                        .withAcceptedItemType("Number:Energy").build(),
                ChannelBuilder.create(new ChannelUID("test:thing:uid:forecast-day-after-tomorrow"))
                        .withAcceptedItemType("Number:Energy").build())));
        Configuration configuration = mock(Configuration.class);
        when(configuration.get("subType")).thenReturn("solar");
        when(thing.getConfiguration()).thenReturn(configuration);
        when(bridgeHandler.getBaseURL()).thenReturn("http://evcc/api");
        when(bridgeHandler.getMessageRouter()).thenReturn(router);
        EvccForecastHandler localHandler = createHandler();
        localHandler.bridgeHandler = bridgeHandler;
        localHandler.initialize();
        handler = localHandler;
    }

    @Test
    public void scaledForecastChannelAppliesFixtureScaleWhileSolarRemainsUnscaled() {
        JsonArray entry = new JsonArray();
        entry.add(Instant.parse("2026-01-01T10:00:00Z").getEpochSecond());
        entry.add(100);

        JsonArray timeseries = new JsonArray();
        timeseries.add(entry);

        JsonObject solar = new JsonObject();
        solar.addProperty("scale", 2.5);
        solar.add("timeseries", timeseries);

        Objects.requireNonNull(handler).handleUpdate("solar", solar);

        assertTrue(sentTimeSeries.containsKey("forecast-solar"));
        assertTrue(sentTimeSeries.containsKey("forecast-scaled"));

        double unscaledValue = extractSingleValue(Objects.requireNonNull(sentTimeSeries.get("forecast-solar")));
        double scaledValue = extractSingleValue(Objects.requireNonNull(sentTimeSeries.get("forecast-scaled")));

        assertEquals(100.0, unscaledValue, 0.0001);
        assertEquals(250.0, scaledValue, 0.0001);
    }

    @Test
    public void solarAndScaledChannelsAreNeverResetToUndef() {
        JsonObject entry = new JsonObject();
        entry.addProperty("ts", "2026-01-01T10:00:00Z");
        entry.addProperty("val", 100);

        JsonArray timeseries = new JsonArray();
        timeseries.add(entry);

        JsonObject solar = new JsonObject();
        solar.addProperty("scale", 2.5);
        solar.add("timeseries", timeseries);

        Objects.requireNonNull(handler).handleUpdate("solar", solar);

        assertFalse(updatedStates.getOrDefault("forecast-solar", List.of()).contains(UnDefType.UNDEF),
                "forecast-solar must not be reset to UNDEF by createChannelsAndSetStatesFromApiResponse");
        assertFalse(updatedStates.getOrDefault("forecast-scaled", List.of()).contains(UnDefType.UNDEF),
                "forecast-scaled must not be reset to UNDEF by createChannelsAndSetStatesFromApiResponse");
    }

    @Test
    public void splitSolarPayloadSupportsTimeseriesAndDailyDetails() {
        JsonArray entry = new JsonArray();
        entry.add(Instant.parse("2026-01-01T10:00:00Z").getEpochSecond());
        entry.add(100);
        JsonArray timeseries = new JsonArray();
        timeseries.add(entry);

        Objects.requireNonNull(handler).handleUpdate("solar", timeseries);

        JsonObject details = new JsonObject();
        details.addProperty("scale", 2.0);
        JsonArray days = new JsonArray();
        days.add(solarDay(0, 1000.0, true));
        days.add(solarDay(1, 2000.0, true));
        days.add(solarDay(2, 3000.0, false));
        details.add("days", days);

        Objects.requireNonNull(handler).handleUpdate("solarDetails", details);

        assertTrue(sentTimeSeries.containsKey("forecast-solar"));
        assertTrue(sentTimeSeries.containsKey("forecast-scaled"));
        assertEquals(200.0, extractSingleValue(Objects.requireNonNull(sentTimeSeries.get("forecast-scaled"))), 0.0001);
        assertEquals(1000.0, Objects.requireNonNull(extractLastQuantity("forecast-today")).doubleValue(), 0.0001);
        assertEquals(2000.0, Objects.requireNonNull(extractLastQuantity("forecast-tomorrow")).doubleValue(), 0.0001);
        assertEquals(UnDefType.UNDEF, lastState("forecast-day-after-tomorrow"));
    }

    @Test
    public void splitSolarDetailsPreserveTimeseriesAndScaleAcrossPartialUpdates() {
        JsonObject details = new JsonObject();
        details.addProperty("scale", 1.5);
        details.add("days", new JsonArray());
        Objects.requireNonNull(handler).handleUpdate("solarDetails", details);

        JsonArray entry = new JsonArray();
        entry.add(Instant.parse("2026-01-01T10:00:00Z").getEpochSecond());
        entry.add(100);
        JsonArray timeseries = new JsonArray();
        timeseries.add(entry);
        Objects.requireNonNull(handler).handleUpdate("solar", timeseries);

        assertEquals(150.0, extractSingleValue(Objects.requireNonNull(sentTimeSeries.get("forecast-scaled"))), 0.0001);
    }

    @Test
    public void splitLegacyDailyDetailsAreRoutedAndClearIncompleteDays() {
        JsonObject details = new JsonObject();
        details.addProperty("scale", 2);
        details.add("today", legacyDay(400, true));
        details.add("tomorrow", legacyDay(600, true));
        JsonObject forecast = new JsonObject();
        forecast.add("solarDetails", details);

        assertTrue(router.route("forecast", forecast, "solarDetails"));
        assertEquals(400, Objects.requireNonNull(extractLastQuantity("forecast-today")).doubleValue(), 0.0001);
        assertEquals(600, Objects.requireNonNull(extractLastQuantity("forecast-tomorrow")).doubleValue(), 0.0001);

        details.add("tomorrow", legacyDay(700, false));
        assertTrue(router.route("forecast", forecast, "solarDetails"));
        assertEquals(UnDefType.UNDEF, lastState("forecast-tomorrow"));
    }

    @Test
    public void daysUseEvccOrderRegardlessOfOpenhabTimezoneAndClearRemovedDays() {
        JsonObject details = new JsonObject();
        details.addProperty("scale", 1);
        JsonArray days = new JsonArray();
        JsonObject today = solarDay(0, 1000, true);
        days.add(today);
        days.add(solarDay(1, 2000, true));
        details.add("days", days);

        Objects.requireNonNull(handler).handleUpdate("solarDetails", details);
        assertEquals(1000, Objects.requireNonNull(extractLastQuantity("forecast-today")).doubleValue(), 0.0001);
        assertEquals(2000, Objects.requireNonNull(extractLastQuantity("forecast-tomorrow")).doubleValue(), 0.0001);

        details.remove("days");
        Objects.requireNonNull(handler).handleUpdate("solarDetails", details);
        assertEquals(UnDefType.UNDEF, lastState("forecast-today"));
        assertEquals(UnDefType.UNDEF, lastState("forecast-tomorrow"));
    }

    @Test
    public void fullStateAndRefreshUseSplitSolarDetails() {
        JsonArray entry = new JsonArray();
        entry.add(Instant.parse("2026-01-01T10:00:00Z").getEpochSecond());
        entry.add(100);
        JsonArray series = new JsonArray();
        series.add(entry);
        JsonObject details = new JsonObject();
        details.addProperty("scale", 2);
        details.add("today", legacyDay(400, true));
        JsonObject forecast = new JsonObject();
        forecast.add("solar", series);
        forecast.add("solarDetails", details);
        JsonObject state = new JsonObject();
        state.add("forecast", forecast);

        EvccForecastHandler localHandler = Objects.requireNonNull(handler);
        localHandler.initializeThingFromLatestState(state);
        assertEquals(200, extractSingleValue(Objects.requireNonNull(sentTimeSeries.get("forecast-scaled"))), 0.0001);
        assertEquals(400, Objects.requireNonNull(extractLastQuantity("forecast-today")).doubleValue(), 0.0001);

        details.add("today", legacyDay(500, true));
        when(bridgeHandler.getCachedEvccState()).thenReturn(state);
        localHandler.handleCommand(new ChannelUID("test:thing:uid:forecast-today"), RefreshType.REFRESH);
        assertEquals(500, Objects.requireNonNull(extractLastQuantity("forecast-today")).doubleValue(), 0.0001);
    }

    @Test
    public void solarSeriesWaitsForScale() {
        JsonArray point = new JsonArray();
        point.add(Instant.parse("2026-01-01T10:00:00Z").getEpochSecond());
        point.add(100);
        JsonArray series = new JsonArray();
        series.add(point);
        JsonObject forecast = new JsonObject();
        forecast.add("solar", series);
        assertTrue(router.route("forecast", forecast, "solar"));
        assertTrue(sentTimeSeries.containsKey("forecast-solar"));
        assertFalse(sentTimeSeries.containsKey("forecast-scaled"));
    }

    @Test
    public void initializationCreatesBothForecastChannelsTogether() {
        ThingTypeUID type = new ThingTypeUID("evcc", "forecast");
        ThingUID uid = new ThingUID(type, "solar");
        Thing newThing = ThingBuilder.create(type, uid).withConfiguration(new Configuration(Map.of("subType", "solar")))
                .build();
        AtomicReference<@Nullable Thing> updatedThing = new AtomicReference<>();
        EvccForecastHandler newHandler = new EvccForecastHandler(newThing, channelTypeRegistry) {
            @Override
            public void updateThing(Thing updated) {
                updatedThing.set(updated);
            }

            @Override
            protected boolean isLinked(ChannelUID channelUID) {
                return false;
            }

            @Override
            protected void updateStatus(ThingStatus status) {
            }
        };
        JsonObject forecast = new JsonObject();
        forecast.add("solar", new JsonArray());
        JsonObject state = new JsonObject();
        state.add("forecast", forecast);
        newHandler.initializeThingFromLatestState(state);

        Thing result = Objects.requireNonNull(updatedThing.get());
        assertNotNull(result.getChannel(new ChannelUID(uid, "forecast-solar")));
        assertNotNull(result.getChannel(new ChannelUID(uid, "forecast-scaled")));
    }

    @Test
    public void detailsWithUnchangedScaleDoNotRepublishTimeseries() {
        JsonArray point = new JsonArray();
        point.add(Instant.parse("2026-01-01T10:00:00Z").getEpochSecond());
        point.add(100);
        JsonArray series = new JsonArray();
        series.add(point);
        EvccForecastHandler localHandler = Objects.requireNonNull(handler);
        localHandler.handleUpdate("solar", series);
        JsonObject details = new JsonObject();
        details.addProperty("scale", 2);
        localHandler.handleUpdate("solarDetails", details);
        sentTimeSeries.clear();
        details.add("today", legacyDay(500, true));
        localHandler.handleUpdate("solarDetails", details);
        assertFalse(sentTimeSeries.containsKey("forecast-scaled"));
        assertEquals(500, Objects.requireNonNull(extractLastQuantity("forecast-today")).doubleValue(), 0.0001);
    }

    @Test
    public void withdrawnOrEmptySolarSeriesClearCachedAndPublishedChannels() {
        JsonArray point = new JsonArray();
        point.add(Instant.parse("2026-01-01T10:00:00Z").getEpochSecond());
        point.add(100);
        JsonArray series = new JsonArray();
        series.add(point);
        EvccForecastHandler localHandler = Objects.requireNonNull(handler);
        localHandler.handleUpdate("solar", series);

        localHandler.handleUpdate("solar", JsonNull.INSTANCE);
        assertEquals(UnDefType.UNDEF, lastState("forecast-solar"));
        assertEquals(UnDefType.UNDEF, lastState("forecast-scaled"));

        localHandler.handleUpdate("solar", series);
        localHandler.handleUpdate("solar", new JsonArray());
        assertEquals(UnDefType.UNDEF, lastState("forecast-solar"));
        assertEquals(UnDefType.UNDEF, lastState("forecast-scaled"));
    }

    @Test
    public void mergedSolarUpdatePublishesSeriesWithItsNewScale() {
        JsonArray point = new JsonArray();
        point.add(Instant.parse("2026-01-01T10:00:00Z").getEpochSecond());
        point.add(100);
        JsonArray series = new JsonArray();
        series.add(point);
        JsonObject details = new JsonObject();
        details.addProperty("scale", 2.5);
        JsonObject forecast = new JsonObject();
        forecast.add("solar", series);
        forecast.add("solarDetails", details);

        Objects.requireNonNull(handler).handleUpdate("solarMerged", forecast);

        assertEquals(250.0, extractSingleValue(Objects.requireNonNull(sentTimeSeries.get("forecast-scaled"))), 0.0001);
    }

    @Test
    public void omittedDayDoesNotShiftLaterTimestampedDays() {
        JsonArray days = new JsonArray();
        days.add(solarDay(0, 1000, true));
        days.add(solarDay(2, 3000, true));
        JsonObject details = new JsonObject();
        details.add("days", days);

        Objects.requireNonNull(handler).handleUpdate("solarDetails", details);

        assertEquals(1000, Objects.requireNonNull(extractLastQuantity("forecast-today")).doubleValue(), 0.0001);
        assertEquals(UnDefType.UNDEF, lastState("forecast-tomorrow"));
        assertEquals(3000, Objects.requireNonNull(extractLastQuantity("forecast-day-after-tomorrow")).doubleValue(),
                0.0001);
    }

    @Test
    public void nullDetailsClearPreviousValues() {
        JsonObject details = new JsonObject();
        details.addProperty("scale", 2);
        details.add("today", legacyDay(500, true));
        EvccForecastHandler localHandler = Objects.requireNonNull(handler);
        localHandler.handleUpdate("solarDetails", details);
        localHandler.handleUpdate("solarDetails", JsonNull.INSTANCE);
        assertEquals(UnDefType.UNDEF, lastState("forecast-today"));
        assertEquals(UnDefType.UNDEF, lastState("forecast-scale"));
        assertEquals(UnDefType.UNDEF, lastState("forecast-scaled"));
    }

    private JsonObject legacyDay(double energy, boolean complete) {
        JsonObject day = new JsonObject();
        day.addProperty("energy", energy);
        day.addProperty("complete", complete);
        return day;
    }

    private State lastState(String channelId) {
        List<State> states = Objects.requireNonNull(updatedStates.get(channelId));
        return states.get(states.size() - 1);
    }

    private com.google.gson.JsonObject solarDay(int offset, double energy, boolean complete) {
        long midnight = Instant.parse("2026-01-01T10:00:00Z").getEpochSecond() + offset * 86400L;
        com.google.gson.JsonObject day = new com.google.gson.JsonObject();
        day.addProperty("ts", midnight);
        day.addProperty("energy", energy);
        day.addProperty("complete", complete);
        return day;
    }

    private @Nullable QuantityType<?> extractLastQuantity(String channelId) {
        List<State> states = updatedStates.get(channelId);
        if (states == null || states.isEmpty()) {
            throw new AssertionError("No state for " + channelId);
        }
        return states.get(states.size() - 1).as(QuantityType.class);
    }

    private double extractSingleValue(TimeSeries timeSeries) {
        return timeSeries.getStates().findFirst().map(e -> e.state().as(QuantityType.class)).map(q -> q.doubleValue())
                .orElseThrow();
    }
}
