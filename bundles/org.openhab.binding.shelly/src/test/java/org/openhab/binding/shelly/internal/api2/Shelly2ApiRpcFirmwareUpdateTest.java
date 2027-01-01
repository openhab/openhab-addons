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
package org.openhab.binding.shelly.internal.api2;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.shelly.internal.ShellyDevices.THING_TYPE_SHELLYPLUS1PM;
import static org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.SHELLYRPC_METHOD_UPDATE;

import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.shelly.internal.api.ShellyApiException;
import org.openhab.binding.shelly.internal.api.ShellyDeviceProfile;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2AuthChallenge;
import org.openhab.binding.shelly.internal.config.ShellyApiConfiguration;
import org.openhab.binding.shelly.internal.config.ShellyBindingConfiguration;
import org.openhab.binding.shelly.internal.config.ShellyBindingRuntimeConfig;
import org.openhab.binding.shelly.internal.handler.ShellyThingInterface;
import org.openhab.binding.shelly.internal.handler.ShellyThingTable;
import org.openhab.core.net.NetworkAddressService;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests the Shelly.Update request created from the update parameters of the Shelly Manager.
 *
 * @author Gerhard Braun - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class Shelly2ApiRpcFirmwareUpdateTest {

    @ParameterizedTest
    @ValueSource(strings = { "http://192.0.2.20/firmware/fw.zip", "http://192.0.2.20/update/fw.zip",
            "http://192.0.2.20/fw-2.3.0-beta1.zip", "http://192.0.2.20/fw?update=true&url=x" })
    void customUrlIsSentUnchanged(String url) throws Exception {
        JsonObject params = requestParams("url=" + url);

        assertEquals(url, params.get("url").getAsString());
        assertFalse(params.has("stage"));
    }

    @Test
    void releaseUpdateSelectsStableStage() throws Exception {
        JsonObject params = requestParams("update=true");

        assertEquals("stable", params.get("stage").getAsString());
        assertFalse(params.has("url"));
    }

    @Test
    void betaUpdateSelectsBetaStage() throws Exception {
        JsonObject params = requestParams("beta=true");

        assertEquals("beta", params.get("stage").getAsString());
        assertFalse(params.has("url"));
    }

    private static JsonObject requestParams(String updateParameter) throws Exception {
        RecordingApi api = buildApi();

        api.firmwareUpdate(updateParameter);

        JsonObject request = JsonParser.parseString(api.request).getAsJsonObject();
        assertEquals(SHELLYRPC_METHOD_UPDATE, request.get("method").getAsString());
        return request.getAsJsonObject("params");
    }

    private static RecordingApi buildApi() throws Exception {
        ShellyDeviceProfile profile = new ShellyDeviceProfile(THING_TYPE_SHELLYPLUS1PM);
        profile.initialized = true;
        profile.alwaysOn = false; // plain HTTP, no WebSocket needed

        Thing ohThing = mock(Thing.class);
        when(ohThing.getUID()).thenReturn(new ThingUID(THING_TYPE_SHELLYPLUS1PM, "test"));

        HttpClient httpClient = mock(HttpClient.class);
        ShellyThingInterface thing = mock(ShellyThingInterface.class);
        when(thing.getThing()).thenReturn(ohThing);
        when(thing.getHttpClient()).thenReturn(httpClient);
        when(thing.getProfile()).thenReturn(profile);

        ShellyBindingConfiguration raw = ShellyBindingConfiguration
                .fromProperties(Map.of(ShellyBindingConfiguration.CONFIG_LOCAL_IP, "192.168.1.1"));
        ShellyBindingRuntimeConfig bindingConfig = new ShellyBindingRuntimeConfig(raw, 8080,
                mock(NetworkAddressService.class));

        return new RecordingApi(thing, new ShellyApiConfiguration(bindingConfig, "test-rpc", ""));
    }

    private static class RecordingApi extends Shelly2ApiRpc {
        private String request = "";

        RecordingApi(ShellyThingInterface thing, ShellyApiConfiguration config) {
            super("test-rpc", mock(ShellyThingTable.class), thing, config, mock(WebSocketClient.class),
                    mock(ScheduledExecutorService.class));
        }

        @Override
        public String httpPost(@Nullable Shelly2AuthChallenge auth, String data) throws ShellyApiException {
            request = data;
            return "{}";
        }
    }
}
