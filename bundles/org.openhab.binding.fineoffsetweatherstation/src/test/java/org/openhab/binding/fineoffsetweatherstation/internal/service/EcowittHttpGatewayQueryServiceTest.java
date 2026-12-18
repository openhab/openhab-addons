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
package org.openhab.binding.fineoffsetweatherstation.internal.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.EOFException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import org.assertj.core.api.Assertions;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.junit.jupiter.api.Test;
import org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetGatewayConfiguration;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.SensorGatewayBinding;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.SensorDevice;

/**
 * Tests the requests of the {@link EcowittHttpGatewayQueryService} against a simulated gateway.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class EcowittHttpGatewayQueryServiceTest {

    private static final String VERSION = "{\"version\":\"Version: GW1100A_V2.3.4\",\"platform\":\"ecowitt\"}";
    private static final String DEVICE_INFO = "{\"rf_freq\":\"2\",\"sensorType\":\"1\"}";
    private static final String PAGE_1 = "[{\"img\":\"wh51\",\"type\":\"14\",\"name\":\"Soil moisture CH1\","
            + "\"id\":\"FBF08\",\"batt\":\"5\",\"signal\":\"4\",\"idst\":\"1\"}]";
    private static final String PAGE_2 = "[{\"img\":\"wh51\",\"type\":\"15\",\"name\":\"Soil moisture CH2\","
            + "\"id\":\"FBF09\",\"batt\":\"5\",\"signal\":\"4\",\"idst\":\"1\"}]";

    /**
     * A response body for a status 200, an Integer for another status, an exception for a failed connection, or null
     * for a timeout.
     */
    private static EcowittHttpGatewayQueryService service(Map<String, @Nullable Object> responses) throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.newRequest(anyString())).thenAnswer(invocation -> {
            String url = invocation.getArgument(0);
            Object response = responses.get(url.substring(url.lastIndexOf('/') + 1));
            Request request = mock(Request.class);
            when(request.timeout(anyLong(), any())).thenReturn(request);
            if (response == null) {
                when(request.send()).thenThrow(new TimeoutException());
            } else if (response instanceof Exception cause) {
                when(request.send()).thenThrow(new ExecutionException(cause));
            } else {
                ContentResponse contentResponse = mock(ContentResponse.class);
                when(contentResponse.getStatus()).thenReturn(response instanceof Integer status ? status : 200);
                when(contentResponse.getContentAsString()).thenReturn(response instanceof String s ? s : "");
                when(request.send()).thenReturn(contentResponse);
            }
            return request;
        });
        FineOffsetGatewayConfiguration config = new FineOffsetGatewayConfiguration();
        config.ip = "192.0.2.1";
        return new EcowittHttpGatewayQueryService(config, null, httpClient);
    }

    @Test
    void gatewayWithOnePageIsRead() throws Exception {
        // the page count is not advertised, so a second page is tried; an error there means there is none
        EcowittHttpGatewayQueryService service = service(Map.of("get_version", VERSION, "get_device_info", DEVICE_INFO,
                "get_sensors_info?page=1", PAGE_1, "get_sensors_info?page=2", 404));
        Assertions.assertThat(service.getRegisteredSensors()).containsOnlyKeys(SensorGatewayBinding.WH51_CH1);
    }

    @Test
    void timedOutPageFailsTheRead() throws Exception {
        // a page that did not arrive may hold paired sensors, which must not be reported as gone
        HashMap<String, @Nullable Object> responses = new HashMap<>(
                Map.of("get_version", VERSION, "get_device_info", DEVICE_INFO, "get_sensors_info?page=1", PAGE_1));
        responses.put("get_sensors_info?page=2", null);
        Assertions.assertThat(service(responses).getRegisteredSensors()).isNull();
    }

    @Test
    void droppedConnectionOnUnadvertisedPageEndsTheList() throws Exception {
        // older firmware may close the connection on a page it does not have
        EcowittHttpGatewayQueryService service = service(Map.of("get_version", VERSION, "get_device_info", DEVICE_INFO,
                "get_sensors_info?page=1", PAGE_1, "get_sensors_info?page=2", new EOFException()));
        Assertions.assertThat(service.getRegisteredSensors()).containsOnlyKeys(SensorGatewayBinding.WH51_CH1);
    }

    @Test
    void droppedConnectionOnPageReadBeforeFailsTheRead() throws Exception {
        Map<String, @Nullable Object> responses = new HashMap<>(
                Map.of("get_version", VERSION, "get_device_info", DEVICE_INFO, "get_sensors_info?page=1", PAGE_1,
                        "get_sensors_info?page=2", PAGE_2, "get_sensors_info?page=3", 404));
        EcowittHttpGatewayQueryService service = service(responses);
        Assertions.assertThat(service.getRegisteredSensors()).containsOnlyKeys(SensorGatewayBinding.WH51_CH1,
                SensorGatewayBinding.WH51_CH2);

        responses.put("get_sensors_info?page=2", new EOFException());
        // a page-1-only list would make the sensor on page 2 look unpaired
        Assertions.assertThat(service.getRegisteredSensors()).isNull();
    }

    @Test
    void sensorNamesFromTheLiveDataAreAddedToTheSensorList() throws Exception {
        // get_sensors_info only has generic names; the names users give are in the live data
        String liveData = "{\"ch_soil\":[{\"channel\":\"1\",\"name\":\"Planter\",\"humidity\":\"40%\"}]}";
        EcowittHttpGatewayQueryService service = service(Map.of("get_version", VERSION, "get_device_info", DEVICE_INFO,
                "get_sensors_info?page=1", PAGE_1, "get_sensors_info?page=2", 404, "get_livedata_info", liveData));
        Assertions.assertThat(service.getMeasuredValues()).isNotNull();
        Map<SensorGatewayBinding, SensorDevice> sensors = Objects.requireNonNull(service.getRegisteredSensors());
        SensorDevice planter = Objects.requireNonNull(sensors.get(SensorGatewayBinding.WH51_CH1));
        Assertions.assertThat(planter.getName()).isEqualTo("Planter");
    }

    @Test
    void missingAdvertisedPageFailsTheRead() throws Exception {
        // a page the gateway announced would make its sensors look unpaired if it were skipped
        String version = "{\"version\":\"Version: GW1100A_V2.4.6\",\"platform\":\"ecowitt\",\"sensorid_page\":\"2\"}";
        EcowittHttpGatewayQueryService service = service(Map.of("get_version", version, "get_device_info", DEVICE_INFO,
                "get_sensors_info?page=1", PAGE_1, "get_sensors_info?page=2", 404));
        Assertions.assertThat(service.getRegisteredSensors()).isNull();
    }
}
