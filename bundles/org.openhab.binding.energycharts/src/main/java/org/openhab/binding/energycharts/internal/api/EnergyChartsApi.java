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

import static org.eclipse.jetty.http.HttpMethod.GET;
import static org.eclipse.jetty.http.HttpStatus.OK_200;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.energycharts.internal.EnergyChartsConfiguration;
import org.openhab.binding.energycharts.internal.MarketPrice;
import org.openhab.binding.energycharts.internal.TimeRange;
import org.openhab.binding.energycharts.internal.dto.EnergyChartsApiData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;

/**
 * Retrieves day-ahead prices from the Energy-Charts API and converts them into {@link MarketPrice} objects using the
 * thing configuration.
 *
 * @author Thomas Leber - Initial contribution
 */
@NonNullByDefault
public class EnergyChartsApi {
    private static final String URL = "https://api.energy-charts.info/price";
    private static final int REQUEST_TIMEOUT_SECONDS = 10;

    private final Logger logger = LoggerFactory.getLogger(EnergyChartsApi.class);
    private final Gson gson = new Gson();
    private final HttpClient httpClient;

    private final String biddingZone;

    public EnergyChartsApi(HttpClient httpClient, EnergyChartsConfiguration config) {
        this.httpClient = httpClient;

        biddingZone = config.biddingZone;
    }

    /**
     * Get the prices of the given time range.
     *
     * @param start the start of the range
     * @param end the end of the range
     *
     * @return the prices, sorted by time
     *
     * @throws EnergyChartsApiException if the request fails or the response cannot be parsed
     */
    public SortedSet<MarketPrice> getData(Instant start, Instant end) throws EnergyChartsApiException {
        String requestUrl = URL + "?bzn=" + biddingZone + "&start=" + start.getEpochSecond() + "&end="
                + end.getEpochSecond();

        String content = fetch(requestUrl);
        try {
            return parseData(content);
        } catch (JsonSyntaxException e) {
            throw new EnergyChartsApiException("@text/error.json");
        }
    }

    /**
     * Convert a market price as returned by the API into a {@link MarketPrice}.
     *
     * @param marketPrice the market price in EUR/MWh
     * @param timeRange the time range the price is valid for
     *
     * @return the price in EUR/kWh
     */
    MarketPrice toPrice(double marketPrice, TimeRange timeRange) {
        return new MarketPrice(marketPrice / 1000.0, timeRange);
    }

    private String fetch(String url) throws EnergyChartsApiException {
        logger.trace("API request: '{}'", url);

        try {
            ContentResponse response = httpClient.newRequest(url).method(GET)
                    .timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS).send();
            int httpStatus = response.getStatus();
            String content = response.getContentAsString();
            logger.trace("API response: status = {}, content = '{}'", httpStatus, content);

            if (httpStatus != OK_200) {
                throw new EnergyChartsApiException("@text/error.statuscode [\"" + httpStatus + "\"]");
            }
            if (content == null || content.isBlank()) {
                throw new EnergyChartsApiException("@text/error.empty.data");
            }
            return content;
        } catch (ExecutionException e) {
            throw new EnergyChartsApiException("@text/error.execution");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EnergyChartsApiException("@text/error.interrupted");
        } catch (TimeoutException e) {
            throw new EnergyChartsApiException("@text/error.timeout");
        }
    }

    private SortedSet<MarketPrice> parseData(String content) throws EnergyChartsApiException {
        @Nullable
        EnergyChartsApiData apiData = gson.fromJson(content, EnergyChartsApiData.class);
        List<@Nullable Long> unixSeconds = apiData == null ? null : apiData.unixSeconds;
        List<@Nullable Double> prices = apiData == null ? null : apiData.prices;
        if (unixSeconds == null || prices == null || unixSeconds.size() != prices.size() || unixSeconds.size() < 2) {
            throw new EnergyChartsApiException("@text/error.json");
        }
        List<Instant> starts = toInstants(unixSeconds);

        SortedSet<MarketPrice> result = new TreeSet<>();
        for (int index = 0; index < starts.size(); index++) {
            Double marketPrice = prices.get(index);
            if (marketPrice == null) {
                continue;
            }
            Instant start = starts.get(index);
            Instant end = getIntervalEnd(starts, index);
            result.add(toPrice(marketPrice, new TimeRange(start, end)));
        }
        return result;
    }

    private List<Instant> toInstants(List<@Nullable Long> unixSeconds) throws EnergyChartsApiException {
        List<Instant> instants = new ArrayList<>(unixSeconds.size());
        for (Long seconds : unixSeconds) {
            if (seconds == null) {
                throw new EnergyChartsApiException("@text/error.json");
            }
            try {
                instants.add(Instant.ofEpochSecond(seconds));
            } catch (DateTimeException e) {
                throw new EnergyChartsApiException("@text/error.json");
            }
        }
        return instants;
    }

    private Instant getIntervalEnd(List<Instant> starts, int index) throws EnergyChartsApiException {
        Instant start = starts.get(index);
        Instant end;
        if (index + 1 < starts.size()) {
            end = starts.get(index + 1);
        } else {
            Instant previousStart = starts.get(index - 1);
            try {
                end = start.plus(Duration.between(previousStart, start));
            } catch (DateTimeException | ArithmeticException e) {
                throw new EnergyChartsApiException("@text/error.json");
            }
        }
        if (!end.isAfter(start)) {
            throw new EnergyChartsApiException("@text/error.json");
        }
        return end;
    }
}
