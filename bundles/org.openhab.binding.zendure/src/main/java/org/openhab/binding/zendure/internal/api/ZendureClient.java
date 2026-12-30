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

import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.http.HttpURI;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

/**
 * The {@link ZendureClient} reads the state of a device from its local HTTP API.
 *
 * @author Michael Haener - Initial contribution
 */
@NonNullByDefault
public class ZendureClient {

    private static final String REPORT_PATH = "/properties/report";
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
        ContentResponse response;
        try {
            response = httpClient.newRequest(HttpURI.from("http", hostname, port, REPORT_PATH).toURI())
                    .timeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).send();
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
        try {
            ZendureReportDTO report = gson.fromJson(response.getContentAsString(), ZendureReportDTO.class);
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
}
