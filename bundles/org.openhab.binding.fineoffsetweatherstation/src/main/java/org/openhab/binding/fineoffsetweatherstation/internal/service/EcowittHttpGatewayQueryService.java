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

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetGatewayConfiguration;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.SensorGatewayBinding;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.MeasuredValue;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.SensorDevice;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.SystemInfo;
import org.openhab.binding.fineoffsetweatherstation.internal.handler.ThingStatusListener;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;

/**
 * Queries a gateway via the Ecowitt HTTP API.
 * <p>
 * The endpoints return the data pre-decoded as JSON; {@link EcowittDataParser} converts them into the same domain
 * objects the TCP services produce, so the handler does not need to know which transport is in use.
 *
 * @author Andreas Berger - Initial contribution
 * @author Christopher Smith - Shared HTTP client, MAC address
 */
@NonNullByDefault
public class EcowittHttpGatewayQueryService extends GatewayQueryService {

    private static final int MAX_SENSOR_PAGES = 8;

    private final EcowittDataParser parser = new EcowittDataParser();
    private final HttpClient httpClient;
    /** Whether the last request timed out, as opposed to being refused or answered; only used by the refresh job. */
    private boolean lastRequestTimedOut;
    /** The names the user gave the sensors, from the last live data. */
    private volatile Map<SensorGatewayBinding, String> sensorNames = Map.of();

    /**
     * The highest page that a gateway without an advertised page count has answered with a sensor page. Only used by
     * the refresh job.
     */
    private int highestUnadvertisedPageRead = 1;

    public EcowittHttpGatewayQueryService(FineOffsetGatewayConfiguration config,
            @Nullable ThingStatusListener thingStatusListener, HttpClient httpClient) {
        super(config, thingStatusListener);
        this.httpClient = httpClient;
    }

    @Override
    public @Nullable String getMacAddress() {
        // the response also holds the Wi-Fi password, so it must not be logged
        String response = get("get_network_info", false);
        return response == null ? null : parser.parseMacAddress(response);
    }

    @Override
    public @Nullable String getFirmwareVersion() {
        String response = get("get_version");
        return response == null ? null : parser.parseFirmwareVersion(response);
    }

    @Override
    public @Nullable Map<SensorGatewayBinding, SensorDevice> getRegisteredSensors() {
        String version = get("get_version");
        if (version == null) {
            return null;
        }
        boolean advertised = parser.parseAdvertisedSensorPageCount(version) != null;
        int pageCount = Math.min(parser.parseSensorPageCount(version), MAX_SENSOR_PAGES);
        @Nullable
        SystemInfo systemInfo = fetchSystemInfo();
        // null if unknown: then the outdoor unit at index 0 cannot be told apart (WH24 or WH65)
        Boolean useWh24 = systemInfo == null ? null : systemInfo.isUseWh24();
        List<String> pages = new ArrayList<>();
        for (int page = 1; page <= pageCount; page++) {
            String response = get("get_sensors_info?page=" + page);
            if (!advertised && page > 1) {
                if (response == null || !parser.isSensorPage(response)) {
                    if (page > highestUnadvertisedPageRead && (response != null || !lastRequestTimedOut)) {
                        // the page count is only assumed: a gateway refusing a page it never answered, or answering it
                        // with something other than a page, has no more pages
                        break;
                    }
                    // a timeout, or a failure on a page answered before, may hide sensors that are still paired
                    return null;
                }
                highestUnadvertisedPageRead = Math.max(highestUnadvertisedPageRead, page);
            }
            if (response == null) {
                // a missing page would make its sensors look unpaired
                return null;
            }
            pages.add(response);
        }
        Map<SensorGatewayBinding, SensorDevice> sensors = parser.parseSensors(pages, useWh24);
        if (sensors == null) {
            return null;
        }
        // the sensor list only has generic names; the ones the user gave are in the live data
        Map<SensorGatewayBinding, String> names = sensorNames;
        Map<SensorGatewayBinding, SensorDevice> named = new LinkedHashMap<>();
        sensors.forEach((binding, device) -> named.put(binding, device.withName(names.get(binding))));
        return named;
    }

    @Override
    public @Nullable SystemInfo fetchSystemInfo() {
        String response = get("get_device_info");
        return response == null ? null : parser.parseSystemInfo(response);
    }

    @Override
    public @Nullable Collection<MeasuredValue> getMeasuredValues() {
        String response = get("get_livedata_info");
        if (response == null) {
            return null;
        }
        sensorNames = parser.parseSensorNames(response);
        return parser.parseLiveData(response);
    }

    /**
     * @return {@code true} if the configured device answers {@code get_version} as an Ecowitt HTTP API gateway
     */
    public boolean isEcowittGateway() {
        String response = get("get_version");
        return response != null && parser.isEcowittPlatform(response);
    }

    private @Nullable String get(String endpoint) {
        return get(endpoint, true);
    }

    private @Nullable String get(String endpoint, boolean logResponse) {
        String url = "http://" + config.ip + "/" + endpoint;
        String error;
        lastRequestTimedOut = false;
        try {
            ContentResponse response = httpClient.newRequest(url).timeout(config.timeout, TimeUnit.SECONDS).send();
            if (response.getStatus() == HttpStatus.OK_200) {
                String content = response.getContentAsString();
                updateThingStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
                if (logResponse) {
                    logger.trace("GET {} -> {}", url, content);
                }
                return content;
            }
            error = "HTTP " + response.getStatus();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (TimeoutException e) {
            lastRequestTimedOut = true;
            error = "Request timed out";
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            error = cause == null ? e.getMessage() : cause.getMessage();
        }
        logger.debug("GET {} failed: {}", url, error);
        updateThingStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, error);
        return null;
    }
}
