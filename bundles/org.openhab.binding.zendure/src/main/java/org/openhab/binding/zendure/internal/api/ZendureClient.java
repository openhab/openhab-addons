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
package org.openhab.binding.zendure.internal.api;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.http.HttpURI;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

/**
 * The {@link ZendureClient} reads and writes the properties of a device with its local HTTP API.
 *
 * @author Michael Haener - Initial contribution
 */
@NonNullByDefault
public class ZendureClient {

    private static final String REPORT_PATH = "/properties/report";
    private static final String WRITE_PATH = "/properties/write";
    private static final int TIMEOUT_SECONDS = 5;

    private final HttpClient httpClient;
    private final Gson gson = new Gson();

    public ZendureClient(HttpClient httpClient) {
        this.httpClient = httpClient;
    }

    /**
     * Reads the current report of a device.
     *
     * @param hostname the host name or IP address of the device
     * @param port the HTTP port of the device
     * @return the report, which always contains properties
     * @throws ZendureException if the device cannot be reached or its answer is not a valid report
     * @throws InterruptedException if the thread is interrupted while waiting for the answer
     */
    public ZendureReportDTO getReport(String hostname, int port) throws ZendureException, InterruptedException {
        String answer = send(hostname, port, REPORT_PATH, null);
        try {
            ZendureReportDTO report = gson.fromJson(answer, ZendureReportDTO.class);
            if (report == null || report.properties == null) {
                throw new ZendureException("The answer contains no properties");
            }
            if (report.packData != null) {
                report.packData.removeIf(Objects::isNull);
            }
            return report;
        } catch (JsonParseException e) {
            throw new ZendureException("The answer is not a valid report", e);
        }
    }

    /**
     * Writes properties to a device.
     *
     * @param hostname the host name or IP address of the device
     * @param port the HTTP port of the device
     * @param serialNumber the serial number of the device
     * @param properties the properties to change
     * @throws ZendureException if the device cannot be reached or refuses the request
     * @throws InterruptedException if the thread is interrupted while waiting for the answer
     */
    public void writeProperties(String hostname, int port, String serialNumber, Map<String, Integer> properties)
            throws ZendureException, InterruptedException {
        send(hostname, port, WRITE_PATH, gson.toJson(Map.of("sn", serialNumber, "properties", properties)));
    }

    private String send(String hostname, int port, String path, @Nullable String body)
            throws ZendureException, InterruptedException {
        ContentResponse response;
        try {
            Request request = httpClient.newRequest(HttpURI.from("http", hostname, port, path).toURI())
                    .timeout(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (body != null) {
                request.method(HttpMethod.POST).body(new StringRequestContent("application/json", body));
            }
            response = request.send();
        } catch (TimeoutException e) {
            throw new ZendureException("No answer within " + TIMEOUT_SECONDS + " seconds", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            throw new ZendureException(String.valueOf(cause != null ? cause.getMessage() : e.getMessage()), e);
        } catch (IllegalArgumentException e) {
            throw new ZendureException("Invalid address: " + e.getMessage(), e);
        }
        if (response.getStatus() != HttpStatus.OK_200) {
            throw new ZendureException("Unexpected HTTP status " + response.getStatus());
        }
        return response.getContentAsString();
    }
}
