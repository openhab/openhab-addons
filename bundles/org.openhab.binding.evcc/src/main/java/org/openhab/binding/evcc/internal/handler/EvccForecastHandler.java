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

import static org.openhab.binding.evcc.internal.EvccBindingConstants.*;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.evcc.internal.handler.routing.HandlerRoute;
import org.openhab.binding.evcc.internal.handler.routing.JsonPathExtraction;
import org.openhab.binding.evcc.internal.handler.routing.MessageRouter;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.type.ChannelTypeRegistry;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.TimeSeries;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * The {@link EvccForecastHandler} is responsible for fetching the data from the API response for Forecast things
 *
 * @author Marcel Goerentz - Initial contribution
 */
@NonNullByDefault
public class EvccForecastHandler extends EvccBaseThingHandler {

    private final Logger logger = LoggerFactory.getLogger(EvccForecastHandler.class);
    private final String subType;
    private JsonArray cachedSolarTimeseries = new JsonArray();
    private @Nullable Float solarScale;

    public EvccForecastHandler(Thing thing, ChannelTypeRegistry channelTypeRegistry) {
        super(thing, channelTypeRegistry);
        subType = getPropertyOrConfigValue(PROPERTY_SUBTYPE);
        type = PROPERTY_FORECAST;
    }

    @Override
    public void initialize() {
        super.initialize();
        Optional.ofNullable(bridgeHandler).ifPresent(handler -> {
            endpoint = handler.getBaseURL();
            handler.register(this);
            MessageRouter router = handler.getMessageRouter();
            if (JSON_KEY_SOLAR.equals(subType)) {
                router.registerRoute(
                        new HandlerRoute(JSON_KEY_FORECAST, new JsonPathExtraction("$"), this, "solarMerged"));
            } else {
                router.registerRoute(
                        new HandlerRoute(JSON_KEY_FORECAST, new JsonPathExtraction("$." + subType), this, subType));
            }
        });
    }

    /**
     * The "forecast-&lt;subType&gt;" and "forecast-scaled" channels are populated from the forecast
     * {@link TimeSeries} via {@link #propagate}, not from a matching top-level key in the JSON object
     * passed to {@link #createChannelsAndSetStatesFromApiResponse}. Excluding them here prevents
     * {@link EvccBaseThingHandler#updateChannelStates} from resetting them to UNDEF on every update.
     */
    @Override
    protected Set<String> getChannelIdsExcludedFromReset() {
        return Set.of(getThingKey(subType), getThingKey("scaled"));
    }

    @Override
    public void initializeThingFromLatestState(JsonObject state) {
        logger.trace("Forecast handler {} initializing from state", subType);
        if (state.isJsonNull() || state.isEmpty() || !state.has(JSON_KEY_FORECAST)) {
            logger.debug("No forecast state available for type {}", subType);
            return;
        }
        if (!SUPPORTED_FORECAST_TYPES.contains(subType)) {
            logger.warn("Unsupported forecast type: {}", subType);
            return;
        }
        JsonArray forecastArray = new JsonArray();
        switch (subType) {
            case JSON_KEY_CO2, JSON_KEY_FEED_IN, JSON_KEY_GRID -> {
                forecastArray = extractCorrespondingForecast(state);
                createForecastChannel(getThingKey(subType));
            }
            case JSON_KEY_SOLAR -> {
                forecastArray = extractCorrespondingForecast(state);
                cachedSolarTimeseries = forecastArray.deepCopy();
                solarScale = null;
                JsonObject forecast = state.getAsJsonObject(JSON_KEY_FORECAST);
                JsonObject normalizedDetails = normalizeSolarDetails(forecast);
                createChannelsAndSetStatesFromApiResponse(normalizedDetails);
                createForecastChannel(getThingKey(subType), getThingKey("scaled"));
                propagateScaledForecast();
            }
            default -> {
                logger.warn("Unknown forecast type: {}", subType);
                return;
            }
        }
        if (JSON_KEY_SOLAR.equals(subType) && forecastArray.isEmpty()) {
            clearSolarSeries();
        } else {
            propagate(forecastArray, getThingKey(subType), obj -> parseForecast(obj, getThingKey(subType)));
        }
        logger.trace("Forecast handler {} initialized successfully", subType);
        updateStatus(ThingStatus.ONLINE);
    }

    private void createForecastChannel(String... thingKeys) {
        List<Channel> channels = new ArrayList<>(thing.getChannels());
        boolean changed = false;
        for (String thingKey : thingKeys) {
            ChannelUID channelUID = new ChannelUID(thing.getUID(), thingKey);
            if (channels.stream().anyMatch(channel -> channel.getUID().equals(channelUID))) {
                continue;
            }
            ChannelTypeUID channelTypeUID = new ChannelTypeUID(BINDING_ID, thingKey);
            String acceptedItemType = getAcceptedItemType(thingKey);
            String label = getChannelLabel(thingKey);
            Channel channel = ChannelBuilder.create(channelUID).withLabel(label).withType(channelTypeUID)
                    .withAcceptedItemType(acceptedItemType).build();
            channels.add(channel);
            changed = true;
        }
        if (changed) {
            updateThing(editThing().withChannels(channels).build());
        }
    }

    private String getAcceptedItemType(String thingKey) {
        return switch (thingKey) {
            case "forecast-solar", "forecast-scaled", "forecast-today", "forecast-tomorrow",
                    "forecast-day-after-tomorrow" ->
                "Number:Energy";
            case "forecast-co2" -> "Number:EmissionIntensity";
            case "forecast-feedin", "forecast-grid" -> "Number:EnergyPrice";
            case "forecast-scale" -> "Number";
            default -> "Number";
        };
    }

    private JsonArray extractCorrespondingForecast(JsonObject state) {
        if (!state.has(JSON_KEY_FORECAST) || !state.getAsJsonObject(JSON_KEY_FORECAST).has(subType)) {
            return new JsonArray();
        }
        if (JSON_KEY_SOLAR.equals(subType)) {
            JsonElement solar = state.getAsJsonObject(JSON_KEY_FORECAST).get(subType);
            if (solar.isJsonArray()) {
                return solar.getAsJsonArray();
            }
            if (solar.isJsonObject()) {
                JsonObject solarObject = solar.getAsJsonObject();
                return solarObject.has("timeseries") && solarObject.get("timeseries").isJsonArray()
                        ? solarObject.getAsJsonArray("timeseries")
                        : new JsonArray();
            }
            return new JsonArray();
        } else {
            return state.getAsJsonObject(JSON_KEY_FORECAST).getAsJsonArray(subType);
        }
    }

    private JsonObject normalizeSolarDetails(JsonObject forecast) {
        if (forecast.has("solarDetails") && forecast.get("solarDetails").isJsonObject()) {
            return normalizeSolarDetailsObject(forecast.getAsJsonObject("solarDetails"));
        }
        if (forecast.has(JSON_KEY_SOLAR) && forecast.get(JSON_KEY_SOLAR).isJsonObject()) {
            return normalizeLegacySolarDetails(forecast.getAsJsonObject(JSON_KEY_SOLAR));
        }
        return new JsonObject();
    }

    private JsonObject normalizeLegacySolarDetails(JsonObject solar) {
        JsonObject normalized = new JsonObject();
        if (solar.has(JSON_KEY_SCALE) && solar.get(JSON_KEY_SCALE).isJsonPrimitive()) {
            solarScale = solar.get(JSON_KEY_SCALE).getAsFloat();
            normalized.addProperty(JSON_KEY_SCALE, solarScale);
        }
        for (String key : List.of(JSON_KEY_TODAY, JSON_KEY_TOMORROW, JSON_KEY_DAY_AFTER_TOMORROW)) {
            if (!solar.has(key) || !solar.get(key).isJsonObject()) {
                continue;
            }
            JsonObject day = solar.getAsJsonObject(key);
            JsonElement complete = day.get("complete");
            if (complete != null && complete.isJsonPrimitive() && complete.getAsBoolean() && day.has(JSON_KEY_ENERGY)) {
                normalized.add(key, day.get(JSON_KEY_ENERGY).deepCopy());
            }
        }
        return normalized;
    }

    private JsonObject normalizeSolarDetailsObject(JsonObject details) {
        JsonObject normalized = normalizeLegacySolarDetails(details);
        if (!details.has("days") || !details.get("days").isJsonArray()) {
            return normalized;
        }

        JsonArray days = details.getAsJsonArray("days");
        JsonObject today = solarDay(days, 0);
        if (today != null) {
            if (today.has(JSON_KEY_ENERGY) && today.get(JSON_KEY_ENERGY).isJsonPrimitive()) {
                normalized.add(JSON_KEY_TODAY, today.get(JSON_KEY_ENERGY).deepCopy());
            }
        }
        JsonObject tomorrow = solarDay(days, 1);
        if (tomorrow != null && isCompleteDay(tomorrow) && tomorrow.has(JSON_KEY_ENERGY)
                && tomorrow.get(JSON_KEY_ENERGY).isJsonPrimitive()) {
            normalized.add(JSON_KEY_TOMORROW, tomorrow.get(JSON_KEY_ENERGY).deepCopy());
        }
        JsonObject dayAfterTomorrow = solarDay(days, 2);
        if (dayAfterTomorrow != null && isCompleteDay(dayAfterTomorrow) && dayAfterTomorrow.has(JSON_KEY_ENERGY)
                && dayAfterTomorrow.get(JSON_KEY_ENERGY).isJsonPrimitive()) {
            normalized.add(JSON_KEY_DAY_AFTER_TOMORROW, dayAfterTomorrow.get(JSON_KEY_ENERGY).deepCopy());
        }
        return normalized;
    }

    private boolean isCompleteDay(JsonObject day) {
        return day.has("complete") && day.get("complete").isJsonPrimitive() && day.get("complete").getAsBoolean();
    }

    private @Nullable JsonObject solarDay(JsonArray days, int offset) {
        long baseline = -1;
        for (JsonElement element : days) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject day = element.getAsJsonObject();
            JsonElement timestamp = day.get("ts");
            if (timestamp == null) {
                timestamp = day.get("timestamp");
            }
            if (timestamp != null && timestamp.isJsonPrimitive()) {
                try {
                    long value = timestamp.getAsLong();
                    baseline = baseline < 0 ? value : Math.min(baseline, value);
                } catch (Exception ignored) {
                    // Invalid timestamps fall back to the legacy positional format below.
                }
            }
        }
        if (baseline >= 0) {
            long target = baseline + offset * 86400L;
            for (JsonElement element : days) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject day = element.getAsJsonObject();
                JsonElement timestamp = day.get("ts");
                if (timestamp == null) {
                    timestamp = day.get("timestamp");
                }
                if (timestamp != null && timestamp.isJsonPrimitive()) {
                    try {
                        if (timestamp.getAsLong() == target) {
                            return day;
                        }
                    } catch (Exception ignored) {
                        // Continue checking the remaining entries.
                    }
                }
            }
            return null;
        }
        return offset < days.size() && days.get(offset).isJsonObject() ? days.get(offset).getAsJsonObject() : null;
    }

    private void propagateScaledForecast() {
        Float scale = solarScale;
        if (scale != null && !cachedSolarTimeseries.isEmpty()) {
            propagate(cachedSolarTimeseries, getThingKey("scaled"),
                    obj -> parseScaledForecast(obj, getThingKey(subType), scale), scale);
        }
    }

    private void propagateSolarSeries() {
        if (cachedSolarTimeseries.isEmpty()) {
            clearSolarSeries();
            return;
        }
        propagate(cachedSolarTimeseries, getThingKey(subType), obj -> parseForecast(obj, getThingKey(subType)));
        propagateScaledForecast();
    }

    private void clearSolarSeries() {
        cachedSolarTimeseries = new JsonArray();
        for (String key : List.of(getThingKey(subType), getThingKey("scaled"))) {
            ChannelUID uid = new ChannelUID(thing.getUID(), key);
            if (isLinked(uid)) {
                updateStateIfChanged(uid, UnDefType.UNDEF);
            }
        }
    }

    private void updateSolarDetails(JsonObject details) {
        JsonObject normalized = normalizeSolarDetailsObject(details);
        updateOnlyPresentChannels(normalized);
        for (String key : List.of(JSON_KEY_TODAY, JSON_KEY_TOMORROW, JSON_KEY_DAY_AFTER_TOMORROW)) {
            if (!normalized.has(key)) {
                ChannelUID uid = new ChannelUID(thing.getUID(), getThingKey(key));
                if (isLinked(uid)) {
                    updateStateIfChanged(uid, UnDefType.UNDEF);
                }
            }
        }
        if (solarScale == null) {
            for (String key : List.of(JSON_KEY_SCALE, "scaled")) {
                ChannelUID uid = new ChannelUID(thing.getUID(), getThingKey(key));
                if (isLinked(uid)) {
                    updateStateIfChanged(uid, UnDefType.UNDEF);
                }
            }
        }
    }

    private void refreshSolarChannel(ChannelUID channelUID, JsonObject normalizedDetails) {
        String channelId = channelUID.getId();
        String thingKey = channelId.substring(channelId.lastIndexOf(':') + 1);
        if (!isLinked(channelUID)) {
            return;
        }
        String normalizedKey = thingKey.startsWith("forecast-") ? thingKey.substring("forecast-".length()) : thingKey;
        if (normalizedDetails.has(normalizedKey) && normalizedDetails.get(normalizedKey).isJsonPrimitive()) {
            JsonObject requestedChannel = new JsonObject();
            requestedChannel.add(normalizedKey, normalizedDetails.get(normalizedKey));
            updateOnlyPresentChannels(requestedChannel);
        } else {
            updateStateIfChanged(channelUID, UnDefType.UNDEF);
        }
    }

    @Override
    public synchronized void handleCommand(ChannelUID channelUID, Command command) {
        if (isDisposed()) {
            return;
        }
        if (JSON_KEY_SOLAR.equals(subType) && command instanceof RefreshType) {
            forgetLastState(channelUID);
            Optional.ofNullable(bridgeHandler).ifPresent(handler -> {
                JsonObject state = handler.getCachedEvccState();
                JsonObject forecast = state.has(JSON_KEY_FORECAST) && state.get(JSON_KEY_FORECAST).isJsonObject()
                        ? state.getAsJsonObject(JSON_KEY_FORECAST)
                        : new JsonObject();
                refreshSolarChannel(channelUID, normalizeSolarDetails(forecast));
            });
        } else {
            super.handleCommand(channelUID, command);
        }
    }

    private void propagate(JsonArray array, String key, Function<JsonObject, @Nullable ForecastData> parser) {
        propagate(array, key, parser, 1f);
    }

    private void propagate(JsonArray array, String key, Function<JsonObject, @Nullable ForecastData> parser,
            float scale) {
        ChannelUID uid = new ChannelUID(thing.getUID(), key);
        if (!isLinked(uid)) {
            logger.trace("Channel {} not linked, skipping TimeSeries update", key);
            return;
        }
        TimeSeries ts = getTimeSeries(array, parser, scale);
        logger.trace("Sending TimeSeries for channel {} with {} entries", key, ts.size());
        setForecastChannelState(ts, uid);
        sendTimeSeries(uid, ts);
    }

    @Override
    public void handleUpdate(String key, JsonElement value) {
        logger.trace("Forecast handler {} received update for key '{}'", subType, key);
        JsonArray forecastArray;
        if ("solar".equals(subType) && "solarMerged".equals(key) && value.isJsonObject()) {
            JsonObject forecast = value.getAsJsonObject();
            if (forecast.has("solar") && forecast.get("solar").isJsonArray()
                    && !forecast.getAsJsonArray("solar").isEmpty()) {
                cachedSolarTimeseries = forecast.getAsJsonArray("solar").deepCopy();
            } else {
                clearSolarSeries();
            }

            if (forecast.has("solarDetails") && forecast.get("solarDetails").isJsonObject()) {
                solarScale = null;
                updateSolarDetails(forecast.getAsJsonObject("solarDetails"));
            } else if (forecast.has("solar") && forecast.get("solar").isJsonObject()) {
                solarScale = null;
                updateSolarDetails(forecast.getAsJsonObject("solar"));
            } else {
                solarScale = null;
                updateSolarDetails(new JsonObject());
            }
            propagateSolarSeries();
            logger.trace("Forecast handler {} updated successfully", subType);
            updateStatus(ThingStatus.ONLINE);
            return;
        } else if ("solar".equals(subType) && "solarDetails".equals(key)
                && (value.isJsonObject() || value.isJsonNull())) {
            Float previousScale = solarScale;
            solarScale = null;
            updateSolarDetails(value.isJsonObject() ? value.getAsJsonObject() : new JsonObject());
            if (!Objects.equals(previousScale, solarScale)) {
                propagateScaledForecast();
            }
            logger.trace("Forecast handler {} updated successfully", subType);
            updateStatus(ThingStatus.ONLINE);
            return;
        } else if ("solar".equals(subType) && "solar".equals(key) && value.isJsonArray()) {
            if (value.getAsJsonArray().isEmpty()) {
                clearSolarSeries();
                logger.trace("Forecast handler {} updated successfully", subType);
                updateStatus(ThingStatus.ONLINE);
                return;
            }
            cachedSolarTimeseries = value.getAsJsonArray().deepCopy();
            forecastArray = cachedSolarTimeseries;
            propagateScaledForecast();
        } else if ("solar".equals(subType) && "solar".equals(key) && value.isJsonNull()) {
            clearSolarSeries();
            logger.trace("Forecast handler {} updated successfully", subType);
            updateStatus(ThingStatus.ONLINE);
            return;
        } else if ("solar".equals(subType) && value instanceof JsonObject solar) {
            forecastArray = solar.has("timeseries") && solar.get("timeseries").isJsonArray()
                    ? solar.getAsJsonArray("timeseries")
                    : new JsonArray();
            cachedSolarTimeseries = forecastArray.deepCopy();
            solarScale = null;
            updateSolarDetails(solar);
            propagateScaledForecast();
        } else if (value instanceof JsonArray forecast) {
            forecastArray = forecast;
        } else {
            logger.warn("Forecast handler {} received unexpected value type: {}", subType,
                    value.getClass().getSimpleName());
            return;
        }
        propagate(forecastArray, getThingKey(subType), obj -> parseForecast(obj, getThingKey(subType)));
        logger.trace("Forecast handler {} updated successfully", subType);
        updateStatus(ThingStatus.ONLINE);
    }

    private TimeSeries getTimeSeries(JsonArray forecastArray, Function<JsonObject, @Nullable ForecastData> parser,
            float scale) {
        TimeSeries timeSeries = new TimeSeries(TimeSeries.Policy.REPLACE);
        logger.trace("Processing forecast array with {} entries", forecastArray.size());

        for (JsonElement data : forecastArray) {
            ForecastData parsed = null;
            if (data instanceof JsonObject obj) {
                // Old format: objects with "start", "end", "value" fields
                parsed = parser.apply(obj);
            } else if (data instanceof JsonArray arr) {
                // New array formats
                try {
                    if (arr.size() == 2) {
                        // Solar format: [timestamp, value]
                        long timestamp = arr.get(0).getAsLong();
                        String timestampStr = Instant.ofEpochSecond(timestamp).toString();
                        double value = arr.get(1).getAsNumber().doubleValue() * scale;

                        StateResolver resolver = StateResolver.getInstance();
                        State state = resolver.resolveState(getThingKey(subType), new JsonPrimitive(value));
                        if (state != null) {
                            parsed = new ForecastData(state, timestampStr);
                        }
                    } else if (arr.size() >= 3) {
                        // Other forecast format: [start_timestamp, end_timestamp, value]
                        long startTimestamp = arr.get(0).getAsLong();
                        String timestampStr = Instant.ofEpochSecond(startTimestamp).toString();
                        double value = arr.get(2).getAsNumber().doubleValue() * scale;

                        StateResolver resolver = StateResolver.getInstance();
                        State state = resolver.resolveState(getThingKey(subType), new JsonPrimitive(value));
                        if (state != null) {
                            parsed = new ForecastData(state, timestampStr);
                        }
                    }
                } catch (Exception e) {
                    logger.debug("Failed to parse array forecast entry: {}", arr, e);
                }
            }

            if (parsed != null) {
                try {
                    Instant time = OffsetDateTime.parse(parsed.timestamp()).toInstant();
                    timeSeries.add(time, parsed.value());
                } catch (Exception e) {
                    // Fallback for direct timestamp format
                    try {
                        Instant time = Instant.parse(parsed.timestamp());
                        timeSeries.add(time, parsed.value());
                    } catch (Exception ex) {
                        logger.debug("Failed to parse timestamp: {}", parsed.timestamp(), ex);
                    }
                }
            }
        }
        logger.trace("Created TimeSeries with {} entries from {} forecast array entries", timeSeries.size(),
                forecastArray.size());
        return timeSeries;
    }

    private void setForecastChannelState(TimeSeries timeSeries, ChannelUID channelUID) {
        if (timeSeries.size() == 0) {
            logger.debug("No TimeSeries entries for channel {}, skipping state update", channelUID.getId());
            return;
        }
        Instant now = Instant.now();
        TimeSeries.Entry current = timeSeries.getStates().filter(e -> !e.timestamp().isAfter(now))
                .max(Comparator.comparing(TimeSeries.Entry::timestamp))
                .orElse(timeSeries.getStates().min(Comparator.comparing(TimeSeries.Entry::timestamp))
                        .orElse(new TimeSeries.Entry(now, UnDefType.UNDEF)));

        if (current != null && current.state() != UnDefType.UNDEF) {
            logger.trace("Setting forecast channel {} to state {}", channelUID.getId(), current.state());
            updateState(channelUID, current.state());
        }
    }

    @Nullable
    private ForecastData parseForecast(JsonObject obj, String thingKey) {
        FieldMapping m = getFieldMapping();
        if (m == null) {
            return null;
        }
        return parseValueAndTimestamp(obj.get(m.valueField()), obj.get(m.timestampField()), thingKey);
    }

    @Nullable
    private ForecastData parseScaledForecast(JsonObject obj, String thingKey, float scale) {
        FieldMapping m = getFieldMapping();
        if (m == null) {
            return null;
        }
        return parseValueAndTimestamp(new JsonPrimitive(obj.get(m.valueField()).getAsInt() * scale),
                obj.get(m.timestampField()), thingKey);
    }

    @Nullable
    private ForecastData parseValueAndTimestamp(@Nullable JsonElement valEl, @Nullable JsonElement tsEl,
            String thingKey) {
        if (valEl == null || valEl.isJsonNull() || tsEl == null || tsEl.isJsonNull()) {
            return null;
        }
        StateResolver resolver = StateResolver.getInstance();
        State value = resolver.resolveState(thingKey, valEl);
        if (value == null) {
            return null;
        }
        String ts = tsEl.getAsString();
        if (ts.isEmpty()) {
            return null;
        }
        return new ForecastData(value, ts);
    }

    @Override
    public JsonObject getStateFromCachedState(JsonObject state) {
        if (!state.has(JSON_KEY_FORECAST)) {
            return new JsonObject();
        }
        JsonObject forecasts = state.getAsJsonObject(JSON_KEY_FORECAST);
        if (!forecasts.has(subType)) {
            return new JsonObject();
        }

        JsonObject forecastState = new JsonObject();
        JsonElement value = forecasts.get(subType);
        if (value.isJsonObject()) {
            forecastState = value.getAsJsonObject();
        } else {
            forecastState.add(subType, value);
        }
        return forecastState;
    }

    @Override
    public Object getIdentifier() {
        return subType;
    }

    private record FieldMapping(String valueField, String timestampField) {
    }

    @Nullable
    private FieldMapping getFieldMapping() {
        return switch (subType) {
            case JSON_KEY_CO2, JSON_KEY_FEED_IN, JSON_KEY_GRID -> new FieldMapping("value", "start");
            case JSON_KEY_SOLAR -> new FieldMapping("val", "ts");
            default -> null;
        };
    }

    private record ForecastData(State value, String timestamp) {
    }
}
