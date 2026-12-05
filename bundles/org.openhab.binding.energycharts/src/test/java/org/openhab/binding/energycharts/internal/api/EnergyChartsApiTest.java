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
package org.openhab.binding.energycharts.internal.api;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.SortedSet;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.energycharts.internal.EnergyChartsConfiguration;
import org.openhab.binding.energycharts.internal.MarketPrice;
import org.openhab.core.test.java.JavaTest;

/**
 * Tests for the {@link EnergyChartsApi}.
 *
 * @author Thomas Leber - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@NonNullByDefault
class EnergyChartsApiTest extends JavaTest {
    private static final Instant START = Instant.parse("2024-06-14T22:00:00Z");
    private static final Instant END = Instant.parse("2024-06-16T22:00:00Z");

    private @Mock @NonNullByDefault({}) HttpClient httpClient;
    private @Mock @NonNullByDefault({}) Request request;
    private @Mock @NonNullByDefault({}) ContentResponse response;

    private EnergyChartsConfiguration config = new EnergyChartsConfiguration();

    @BeforeEach
    void setUp() throws Exception {
        when(httpClient.newRequest(anyString())).thenReturn(request);
        when(request.method(HttpMethod.GET)).thenReturn(request);
        when(request.timeout(10, TimeUnit.SECONDS)).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(HttpStatus.OK_200);
        when(response.getContentAsString())
                .thenReturn("{\"unix_seconds\":[1718400000,1718400900,1718401800,1718403600],"
                        + "\"price\":[100.0,200.0,null,400.0],\"unit\":\"EUR / MWh\"}");
        config.biddingZone = "DE-LU";
    }

    @Test
    void testPricesKeepIntervalsFromTimestamps() throws EnergyChartsApiException {
        SortedSet<MarketPrice> prices = new EnergyChartsApi(httpClient, config).getData(START, END);

        // the interval without a price is dropped
        assertThat(prices.size(), is(3));
        MarketPrice first = prices.first();
        assertThat(first.timerange().start(), is(Instant.ofEpochMilli(1718400000000L)));
        assertThat(first.timerange().end(), is(Instant.ofEpochMilli(1718400900000L)));
        assertThat(prices.last().timerange().end(), is(Instant.ofEpochMilli(1718405400000L)));
        // 100 EUR/MWh = 0.1 EUR/kWh
        assertThat(first.price(), is(closeTo(0.1, 1e-12)));
    }

    @Test
    void testBiddingZoneAndTimeRange() throws EnergyChartsApiException {
        config.biddingZone = "AT";
        new EnergyChartsApi(httpClient, config).getData(START, END);

        verify(httpClient).newRequest("https://api.energy-charts.info/price?bzn=AT&start=1718402400&end=1718575200");
    }

    @Test
    void testPricesReturnNot200() {
        when(response.getStatus()).thenReturn(HttpStatus.TOO_MANY_REQUESTS_429);

        EnergyChartsApiException thrown = assertThrows(EnergyChartsApiException.class,
                () -> new EnergyChartsApi(httpClient, config).getData(START, END));
        assertThat(thrown.getMessage(), is("@text/error.statuscode [\"429\"]"));
    }

    @Test
    void testInvalidJson() {
        when(response.getContentAsString()).thenReturn("{\"unix_seconds\":[1718400000],\"price\":[]}");

        assertThrows(EnergyChartsApiException.class, () -> new EnergyChartsApi(httpClient, config).getData(START, END));
    }

    @ParameterizedTest
    @ValueSource(strings = { "{\"unix_seconds\":null,\"price\":[100.0,200.0]}",
            "{\"unix_seconds\":[1718400000,1718400900],\"price\":null}", "{\"price\":[100.0,200.0]}",
            "{\"unix_seconds\":[1718400000,null],\"price\":[100.0,200.0]}",
            "{\"unix_seconds\":[1718400000,9223372036854775807],\"price\":[100.0,200.0]}", "null" })
    void testMalformedDataThrowsApiException(String content) {
        when(response.getContentAsString()).thenReturn(content);

        EnergyChartsApiException thrown = assertThrows(EnergyChartsApiException.class,
                () -> new EnergyChartsApi(httpClient, config).getData(START, END));
        assertThat(thrown.getMessage(), is("@text/error.json"));
    }
}
