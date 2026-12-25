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
package org.openhab.binding.hassbridge.internal.api;

import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.hassbridge.internal.api.dto.EntityStateCompressedEvent;
import org.openhab.binding.hassbridge.internal.api.dto.HomeAssistantConfig;

import com.google.gson.JsonObject;

/**
 * The {@link HomeAssistantConnectionListener} is notified of connection lifecycle events and incoming
 * entity data by the {@link HomeAssistantWebSocketClient}.
 *
 * @author Jimmy Tanagra - Initial contribution
 */
@NonNullByDefault
public interface HomeAssistantConnectionListener {

    /**
     * Called once the WebSocket connection has completed the authentication handshake ({@code auth_ok}).
     */
    void onAuthenticated(String haVersion);

    /**
     * Called when Home Assistant rejects the supplied access token ({@code auth_invalid}).
     *
     * @param message the reason reported by Home Assistant
     */
    void onAuthenticationFailed(String message);

    /**
     * Called when Home Assistant does not support the {@code subscribe_entities} command.
     *
     * @param message the reason reported by Home Assistant
     */
    void onUnsupportedVersion(String message);

    /**
     * Called when the WebSocket connection is closed, whether cleanly or unexpectedly.
     *
     * @param reason the close reason
     */
    void onConnectionClosed(String reason);

    /**
     * Called when a communication error occurs on the WebSocket connection.
     *
     * @param message a description of the error
     */
    void onConnectionError(String message);

    /**
     * Called with the initial configuration snapshot from Home Assistant.
     *
     * @param config the configuration snapshot
     * @param rawConfig the raw JSON configuration object
     */
    void onConfigSnapshot(HomeAssistantConfig config, JsonObject rawConfig);

    /**
     * Called with a device registry snapshot.
     *
     * @param devices device registry entries as supplied by Home Assistant
     */
    void onDeviceRegistrySnapshot(List<JsonObject> devices);

    /**
     * Called with an entity registry snapshot.
     *
     * @param entities entity registry entries as supplied by Home Assistant
     */
    void onEntityRegistrySnapshot(List<JsonObject> entities);

    /**
     * Called with the initial snapshot of a {@code subscribe_entities} subscription: the current states of all
     * requested entities that exist in Home Assistant. Requested entities missing from it do not exist.
     *
     * @param subscriptionRequestId the ID of the request the subscription was made for, as passed to
     *            {@code HomeAssistantWebSocketClient.updateEntitySubscriptions}
     * @param snapshot the payload with the initial entity states
     */
    void onInitialEntityStates(long subscriptionRequestId, EntityStateCompressedEvent snapshot);

    /**
     * Called when a compressed entity event is received from Home Assistant via the WebSocket
     * {@code subscribe_entities} stream after the initial snapshot: added entities, state diffs, or removals.
     *
     * @param compressedEvent the payload containing added entities, state diffs, or removals
     */
    void onCompressedEvent(EntityStateCompressedEvent compressedEvent);

    /**
     * Called when a subscribed weather forecast is received.
     *
     * @param entityId the weather entity ID
     * @param forecastType the Home Assistant forecast type (daily, hourly, or twice_daily)
     * @param forecast the forecast entries
     */
    void onWeatherForecast(String entityId, String forecastType, List<Map<String, Object>> forecast);
}
