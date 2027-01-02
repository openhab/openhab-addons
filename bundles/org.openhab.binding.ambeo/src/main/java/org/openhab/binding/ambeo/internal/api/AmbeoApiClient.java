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
package org.openhab.binding.ambeo.internal.api;

import static org.openhab.binding.ambeo.internal.api.AmbeoApiConstants.*;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.CompletableResponseListener;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * The {@link AmbeoApiClient} talks to the local HTTP API of an AMBEO soundbar.
 * <p>
 * The API is the one used by the soundbar's web app: every call is a GET request whose query names a data path, a
 * role and, for writes, a JSON encoded value such as <code>{"type":"i32_","i32_":20}</code>.
 * <p>
 * Parts of this API client are ported from the MIT licensed Python library
 * <a href="https://github.com/faizpuru/pyambeo">pyambeo</a>, see the NOTICE file.
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
public class AmbeoApiClient {

    private static final Pattern SOURCE_ID = Pattern.compile("[A-Za-z0-9_-]+");

    private final Logger logger = LoggerFactory.getLogger(AmbeoApiClient.class);

    private final HttpClient httpClient;
    private final String baseUrl;

    /**
     * @throws IllegalArgumentException if the host is not a plain host name or IP address
     */
    public AmbeoApiClient(HttpClient httpClient, String host, int port) {
        this.httpClient = httpClient;
        this.baseUrl = createBaseUrl(host, port);
    }

    private static String createBaseUrl(String host, int port) {
        try {
            URI uri = new URI("http", null, host, port, API_BASE_PATH, null, null);
            // A host containing URL syntax such as a path or user info does not come back unchanged.
            String parsedHost = uri.getHost();
            if ((host.equals(parsedHost) || ("[" + host + "]").equals(parsedHost))
                    && API_BASE_PATH.equals(uri.getPath())) {
                return uri.toString();
            }
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Invalid host " + host, e);
        }
        throw new IllegalArgumentException("Invalid host " + host);
    }

    public String getProductName() throws AmbeoApiException {
        return getString(PATH_PRODUCT_NAME);
    }

    public String getDeviceName() throws AmbeoApiException {
        return getString(PATH_DEVICE_NAME);
    }

    public String getSerialNumber() throws AmbeoApiException {
        return getString(PATH_SERIAL_NUMBER);
    }

    public String getFirmwareVersion() throws AmbeoApiException {
        return getString(PATH_FIRMWARE_VERSION);
    }

    public int getVolume() throws AmbeoApiException {
        JsonPrimitive volume = getPrimitive(PATH_VOLUME, TYPE_I32);
        try {
            return volume.getAsInt();
        } catch (NumberFormatException e) {
            throw new AmbeoApiException("Value of " + PATH_VOLUME + " is not a number: " + volume, e);
        }
    }

    public void setVolume(int volume) throws AmbeoApiException {
        setValue(PATH_VOLUME, TYPE_I32, new JsonPrimitive(volume));
    }

    public boolean isMuted() throws AmbeoApiException {
        return getPrimitive(PATH_MUTE, TYPE_BOOL).getAsBoolean();
    }

    public void setMuted(boolean muted) throws AmbeoApiException {
        setValue(PATH_MUTE, TYPE_BOOL, new JsonPrimitive(muted));
    }

    /**
     * @return whether the soundbar is in network standby
     */
    public boolean isInStandby() throws AmbeoApiException {
        String target = getStringField(getValue(PATH_POWER_TARGET, TYPE_POWER_TARGET), FIELD_TARGET);
        if (target == null) {
            throw new AmbeoApiException("Missing power target in response for " + PATH_POWER_TARGET);
        }
        return POWER_TARGET_STANDBY.equals(target);
    }

    /**
     * Puts the soundbar into network standby, if {@link AmbeoModel#supportsStandby()}.
     */
    public void standby(AmbeoModel model) throws AmbeoApiException {
        if (model.isEspresso()) {
            setValue(PATH_MAX_STANDBY, TYPE_BOOL, new JsonPrimitive(true));
        } else {
            requestPowerTarget(POWER_TARGET_STANDBY);
        }
    }

    /**
     * Wakes the soundbar up from network standby, if {@link AmbeoModel#supportsStandby()}.
     */
    public void wake(AmbeoModel model) throws AmbeoApiException {
        if (model.isEspresso()) {
            setValue(PATH_MAX_ONLINE, TYPE_BOOL, new JsonPrimitive(true));
        } else {
            requestPowerTarget(POWER_TARGET_ONLINE);
        }
    }

    /**
     * Requests a power state from the Plus.
     * <p>
     * The power manager of the soundbar can hang if it gets requests in quick succession, so nothing is requested while
     * a change is pending or if the soundbar is already in the requested state.
     */
    private void requestPowerTarget(String target) throws AmbeoApiException {
        JsonElement current = getValue(PATH_POWER_TARGET, TYPE_POWER_TARGET);
        String nextTarget = getStringField(current, FIELD_NEXT_TARGET);
        if (nextTarget != null && !POWER_TARGET_NONE.equals(nextTarget)) {
            logger.debug("Ignoring request for power state {}, change to {} is pending", target, nextTarget);
            return;
        }
        if (target.equals(getStringField(current, FIELD_TARGET))) {
            return;
        }
        JsonObject payload = new JsonObject();
        payload.addProperty(FIELD_TARGET, target);
        payload.addProperty(FIELD_REASON, POWER_REASON_USER_ACTIVITY);
        activate(PATH_POPCORN_POWER_TARGET_REQUEST, payload);
    }

    /**
     * @return the player state such as "playing", "paused" or "stopped", or <code>null</code> if nothing is loaded
     */
    public @Nullable String getPlayerState() throws AmbeoApiException {
        return getStringField(getValue(PATH_PLAYER_DATA, TYPE_PLAY_LOGIC_DATA), FIELD_STATE);
    }

    /**
     * Starts or resumes playback.
     * <p>
     * Like the soundbar's web app, this resumes a paused stream with the toggling pause control (Max) or
     * multi-purpose button (Plus, Mini), as the play control does not resume cast streams.
     */
    public void play(AmbeoModel model) throws AmbeoApiException {
        String state = getPlayerState();
        if (model.isEspresso()) {
            playerControl(PLAYER_STATE_PAUSED.equals(state) ? CONTROL_PAUSE : CONTROL_PLAY);
        } else if (!PLAYER_STATE_PLAYING.equals(state)) {
            pressMultiPurposeButton();
        }
    }

    /**
     * Pauses playback. The API has no stop control, so this is also how playback is stopped.
     * <p>
     * During AirPlay, the soundbar may report the state "paused" although the sending device keeps playing.
     */
    public void pause(AmbeoModel model) throws AmbeoApiException {
        String state = getPlayerState();
        // The controls toggle, so they could start playback if nothing is playing or loaded.
        if (state == null || PLAYER_STATE_PAUSED.equals(state) || PLAYER_STATE_STOPPED.equals(state)) {
            return;
        }
        if (model.isEspresso()) {
            playerControl(CONTROL_PAUSE);
        } else {
            pressMultiPurposeButton();
        }
    }

    public void next() throws AmbeoApiException {
        playerControl(CONTROL_NEXT);
    }

    public void previous() throws AmbeoApiException {
        playerControl(CONTROL_PREVIOUS);
    }

    public String getCurrentSource(AmbeoModel model) throws AmbeoApiException {
        return getPrimitive(model.getCurrentSourcePath(), model.getCurrentSourceType()).getAsString();
    }

    /**
     * @return the inputs the soundbar offers, labelled with the names the user gave them
     */
    public List<AmbeoSource> getSources(AmbeoModel model) throws AmbeoApiException {
        return model.isEspresso() ? getMaxSources() : getPopcornSources();
    }

    /**
     * Selects an input. The Max expects the numeric ID of the input as a value, while the Plus and the Mini have a data
     * path for each input that is activated.
     *
     * @throws IllegalArgumentException if the source cannot be selected or its ID is invalid
     */
    public void selectSource(AmbeoModel model, AmbeoSource source) throws AmbeoApiException {
        if (!source.selectable()) {
            throw new IllegalArgumentException("Source " + source.id() + " cannot be selected");
        }
        if (model.isEspresso()) {
            try {
                setValue(PATH_MAX_AUDIO_INPUT, TYPE_I32, new JsonPrimitive(Integer.parseInt(source.id())));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid source ID " + source.id(), e);
            }
        } else {
            // The ID is not always the last segment of the activation path (e.g. spdif activates optical).
            String path = source.path();
            // An ID the device did not list comes from a command and must not lead to other paths of the API.
            if (path == null && !SOURCE_ID.matcher(source.id()).matches()) {
                throw new IllegalArgumentException("Invalid source ID " + source.id());
            }
            activate(path != null ? path : PATH_POPCORN_INPUT_PREFIX + source.id(), booleanValue(true));
        }
    }

    /**
     * Creates an event queue on the soundbar that collects changes of the model's event paths.
     *
     * @return the ID of the queue
     */
    public String createEventQueue(AmbeoModel model) throws AmbeoApiException {
        JsonArray subscriptions = new JsonArray();
        for (String path : model.getEventPaths()) {
            JsonObject subscription = new JsonObject();
            subscription.addProperty(FIELD_PATH, path);
            subscription.addProperty(FIELD_TYPE, SUBSCRIPTION_TYPE_ITEM_WITH_VALUE);
            subscriptions.add(subscription);
        }
        JsonElement queueId = send(newRequest(FUNCTION_MODIFY_QUEUE, REQUEST_TIMEOUT_SECONDS).param(PARAM_SUBSCRIBE,
                subscriptions.toString()));
        if (queueId instanceof JsonPrimitive primitive && primitive.isString()) {
            return primitive.getAsString();
        }
        throw new AmbeoApiException("Missing queue ID in response to " + FUNCTION_MODIFY_QUEUE);
    }

    /**
     * Waits asynchronously for changes in an event queue. The device answers once events are available, or with an
     * empty list after {@link AmbeoApiConstants#EVENT_POLL_TIMEOUT_SECONDS}.
     * <p>
     * The returned future completes exceptionally with a {@link TimeoutException} if the device did not answer in
     * time, which leaves the queue valid, and with another exception if the queue is lost. Cancelling the future
     * aborts the request.
     */
    public CompletableFuture<List<AmbeoEvent>> pollEventQueue(AmbeoModel model, String queueId) {
        Request request = newRequest(FUNCTION_POLL_QUEUE,
                EVENT_POLL_TIMEOUT_SECONDS + EVENT_POLL_TIMEOUT_MARGIN_SECONDS).param(PARAM_QUEUE_ID, queueId)
                .param(PARAM_TIMEOUT, String.valueOf(EVENT_POLL_TIMEOUT_SECONDS));
        logger.trace("Sending request {}", request.getURI());
        CompletableFuture<List<AmbeoEvent>> events = new CompletableFuture<>();
        new CompletableResponseListener(request).send().whenComplete((response, failure) -> {
            if (failure != null) {
                events.completeExceptionally(failure);
                return;
            }
            try {
                events.complete(parseEvents(model, parseResponse(request, response)));
            } catch (AmbeoApiException | RuntimeException e) {
                events.completeExceptionally(e);
            }
        });
        events.whenComplete((result, failure) -> {
            if (failure instanceof CancellationException) {
                request.abort(failure);
            }
        });
        return events;
    }

    List<AmbeoEvent> parseEvents(AmbeoModel model, JsonElement data) throws AmbeoApiException {
        if (!(data instanceof JsonArray events)) {
            throw new AmbeoApiException("Event queue returned no event list");
        }
        List<AmbeoEvent> result = new ArrayList<>();
        for (JsonElement element : events) {
            if (element instanceof JsonObject event && ITEM_TYPE_UPDATE.equals(getStringField(event, FIELD_ITEM_TYPE))
                    && event.get(FIELD_ITEM_VALUE) instanceof JsonObject itemValue) {
                String path = getStringField(event, FIELD_PATH);
                try {
                    AmbeoEvent parsed = path != null ? parseEvent(model, path, itemValue) : null;
                    if (parsed != null) {
                        result.add(parsed);
                    }
                } catch (NumberFormatException | UnsupportedOperationException e) {
                    logger.debug("Ignoring malformed event for {}: {}", path, itemValue);
                }
            }
        }
        return result;
    }

    /**
     * Converts the value of an update event, which is keyed by its type like the value of a {@code getData}
     * response.
     */
    private static @Nullable AmbeoEvent parseEvent(AmbeoModel model, String path, JsonObject itemValue) {
        if (path.equals(model.getCurrentSourcePath())) {
            return itemValue.get(model.getCurrentSourceType()) instanceof JsonPrimitive source
                    ? new AmbeoEvent.Source(source.getAsString())
                    : null;
        }
        return switch (path) {
            case PATH_VOLUME ->
                itemValue.get(TYPE_I32) instanceof JsonPrimitive volume ? new AmbeoEvent.Volume(volume.getAsInt())
                        : null;
            case PATH_MUTE ->
                itemValue.get(TYPE_BOOL) instanceof JsonPrimitive muted ? new AmbeoEvent.Mute(muted.getAsBoolean())
                        : null;
            case PATH_PLAYER_DATA -> itemValue.get(TYPE_PLAY_LOGIC_DATA) instanceof JsonObject data
                    ? new AmbeoEvent.PlayerState(getStringField(data, FIELD_STATE))
                    : null;
            case PATH_POWER_TARGET -> {
                String target = getStringField(itemValue.get(TYPE_POWER_TARGET), FIELD_TARGET);
                yield target != null ? new AmbeoEvent.Standby(POWER_TARGET_STANDBY.equals(target)) : null;
            }
            default -> null;
        };
    }

    /**
     * Reads the inputs of the Max. The device lists the names of all inputs it knows, so only those that it also offers
     * are returned. It does not report their numeric IDs, which are therefore looked up by the input title.
     */
    private List<AmbeoSource> getMaxSources() throws AmbeoApiException {
        JsonArray inputNames = getRows(PATH_MAX_INPUT_NAMES, 0, MAX_INPUT_ROWS);
        JsonArray inputs = getRows(PATH_MAX_INPUTS, 0, MAX_INPUT_ROWS);
        String machineName = null;
        try {
            machineName = getString(PATH_MACHINE_NAME);
        } catch (AmbeoApiException e) {
            logger.debug("Could not read machine name, assuming the international input set: {}", e.getMessage());
        }
        Map<String, Integer> inputIds = MACHINE_NAME_MAX_CHINA.equals(machineName) ? MAX_CHINA_INPUT_IDS
                : MAX_INPUT_IDS;

        Set<String> available = new HashSet<>();
        for (JsonElement row : inputs) {
            String title = getStringField(row, FIELD_TITLE);
            if (title != null) {
                available.add(title.toLowerCase(Locale.ROOT));
            }
        }

        List<AmbeoSource> sources = new ArrayList<>();
        for (JsonElement row : inputNames) {
            String title = getStringField(row, FIELD_TITLE);
            String label = row instanceof JsonObject object ? getStringField(object.get(FIELD_VALUE), TYPE_STRING)
                    : null;
            if (title == null || label == null) {
                continue;
            }
            String key = title.toLowerCase(Locale.ROOT);
            Integer id = inputIds.get(key);
            if (id != null && available.contains(key)) {
                sources.add(new AmbeoSource(id.toString(), label, null, true));
            }
        }
        return sources;
    }

    /**
     * Reads the inputs of the Plus or the Mini, labelled with the custom name if the user set one. The streaming
     * sources that the device does not list are added as not selectable.
     */
    private List<AmbeoSource> getPopcornSources() throws AmbeoApiException {
        JsonArray rows = getRows(PATH_POPCORN_INPUTS, 0, POPCORN_INPUT_ROWS);
        Map<String, String> customNames = new HashMap<>();
        try {
            if (getValue(PATH_POPCORN_INPUT_LIST, TYPE_POPCORN_INPUT_LIST) instanceof JsonArray inputList) {
                for (JsonElement input : inputList) {
                    String id = getStringField(input, FIELD_ID);
                    String customName = getStringField(input, FIELD_CUSTOM_NAME);
                    if (id != null && customName != null && !id.isEmpty() && !customName.isEmpty()) {
                        customNames.put(id, customName);
                    }
                }
            }
        } catch (AmbeoApiException e) {
            logger.debug("Could not read custom input names, using default names: {}", e.getMessage());
        }

        List<AmbeoSource> sources = new ArrayList<>();
        for (JsonElement row : rows) {
            String id = getStringField(row, FIELD_ID);
            String title = getStringField(row, FIELD_TITLE);
            if (id != null && title != null) {
                sources.add(new AmbeoSource(id, customNames.getOrDefault(id, title), getStringField(row, FIELD_PATH),
                        true));
            }
        }
        POPCORN_STREAMING_SOURCES.forEach((id, label) -> sources.add(new AmbeoSource(id, label, null, false)));
        return sources;
    }

    private void playerControl(String control) throws AmbeoApiException {
        JsonObject payload = new JsonObject();
        payload.addProperty(FIELD_CONTROL, control);
        activate(PATH_PLAYER_CONTROL, payload);
    }

    private void pressMultiPurposeButton() throws AmbeoApiException {
        activate(PATH_POPCORN_MULTI_PURPOSE_BUTTON, booleanValue(true));
    }

    private String getString(String path) throws AmbeoApiException {
        return getPrimitive(path, TYPE_STRING).getAsString();
    }

    private JsonPrimitive getPrimitive(String path, String type) throws AmbeoApiException {
        if (getValue(path, type) instanceof JsonPrimitive primitive) {
            return primitive;
        }
        throw new AmbeoApiException("Value of " + path + " is not a " + type);
    }

    private JsonElement getValue(String path, String type) throws AmbeoApiException {
        JsonElement data = send(newRequest(FUNCTION_GET_DATA, path, ROLE_ALL));
        if (data instanceof JsonObject object && object.get(FIELD_VALUE) instanceof JsonObject value) {
            JsonElement typedValue = value.get(type);
            if (typedValue != null) {
                return typedValue;
            }
        }
        throw new AmbeoApiException("Missing value '" + type + "' in response for " + path);
    }

    private void setValue(String path, String type, JsonPrimitive value) throws AmbeoApiException {
        JsonObject typedValue = new JsonObject();
        typedValue.addProperty(FIELD_TYPE, type);
        typedValue.add(type, value);
        send(newRequest(FUNCTION_SET_DATA, path, ROLE_VALUE).param(PARAM_VALUE, typedValue.toString()));
    }

    private void activate(String path, JsonObject payload) throws AmbeoApiException {
        send(newRequest(FUNCTION_SET_DATA, path, ROLE_ACTIVATE).param(PARAM_VALUE, payload.toString()));
    }

    private JsonArray getRows(String path, int from, int to) throws AmbeoApiException {
        JsonElement data = send(newRequest(FUNCTION_GET_ROWS, path, ROLE_ALL).param(PARAM_FROM, String.valueOf(from))
                .param(PARAM_TO, String.valueOf(to)));
        if (data instanceof JsonObject object && object.get(FIELD_ROWS) instanceof JsonArray rows) {
            return rows;
        }
        throw new AmbeoApiException("Missing rows in response for " + path);
    }

    private static JsonObject booleanValue(boolean value) {
        JsonObject typedValue = new JsonObject();
        typedValue.addProperty(FIELD_TYPE, TYPE_BOOL);
        typedValue.addProperty(TYPE_BOOL, value);
        return typedValue;
    }

    private static @Nullable String getStringField(@Nullable JsonElement element, String field) {
        if (element instanceof JsonObject object && object.get(field) instanceof JsonPrimitive primitive) {
            return primitive.getAsString();
        }
        return null;
    }

    private Request newRequest(String function, String path, String role) {
        return newRequest(function, REQUEST_TIMEOUT_SECONDS).param(PARAM_PATH, path).param(PARAM_ROLES, role);
    }

    private Request newRequest(String function, int timeoutSeconds) {
        return httpClient.newRequest(baseUrl + function).method(HttpMethod.GET)
                .timeout(timeoutSeconds, TimeUnit.SECONDS)
                // The API does not redirect, and a redirect could lead to other services on the network.
                .followRedirects(false)
                // The web app sends a timestamp to bypass caching on the device.
                .param(PARAM_NO_CACHE, String.valueOf(System.currentTimeMillis()));
    }

    private JsonElement send(Request request) throws AmbeoApiException {
        logger.trace("Sending request {}", request.getURI());
        ContentResponse response;
        try {
            response = request.send();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AmbeoConnectionException("Interrupted while sending request", e);
        } catch (TimeoutException | ExecutionException e) {
            throw new AmbeoConnectionException("Request to " + request.getURI() + " failed: " + e.getMessage(), e);
        }
        return parseResponse(request, response);
    }

    private JsonElement parseResponse(Request request, ContentResponse response) throws AmbeoApiException {
        if (response.getStatus() != HttpStatus.OK_200) {
            throw new AmbeoApiException("Request to " + request.getURI() + " returned HTTP " + response.getStatus());
        }
        String content = response.getContentAsString();
        logger.trace("Received response {}", content);
        try {
            return JsonParser.parseString(content);
        } catch (JsonParseException e) {
            throw new AmbeoApiException("Invalid JSON in response to " + request.getURI(), e);
        }
    }
}
