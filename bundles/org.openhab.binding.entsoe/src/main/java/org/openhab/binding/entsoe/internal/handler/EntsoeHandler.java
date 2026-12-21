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
package org.openhab.binding.entsoe.internal.handler;

import static org.openhab.binding.entsoe.internal.EntsoeBindingConstants.CRON_DAILY_AT;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.entsoe.internal.EntsoeBindingConstants;
import org.openhab.binding.entsoe.internal.client.EntsoeClient;
import org.openhab.binding.entsoe.internal.client.EntsoeDocumentParser;
import org.openhab.binding.entsoe.internal.client.EntsoeRequest;
import org.openhab.binding.entsoe.internal.client.SpotPrice;
import org.openhab.binding.entsoe.internal.config.EntsoeConfiguration;
import org.openhab.binding.entsoe.internal.exception.EntsoeConfigurationException;
import org.openhab.binding.entsoe.internal.exception.EntsoeResponseException;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.scheduler.CronScheduler;
import org.openhab.core.scheduler.ScheduledCompletableFuture;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.TimeSeries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link EntsoeHandler} is responsible for handling commands, which are
 * sent to one of the channels.
 *
 * @author Jørgen Melhus - Initial contribution
 * @author Bernd Weymann - Cron scheduling
 */
@NonNullByDefault
public class EntsoeHandler extends BaseThingHandler {

    private final Logger logger = LoggerFactory.getLogger(EntsoeHandler.class);
    private final TimeZoneProvider timeZoneProvider;
    private final EntsoeClient client;
    private final CronScheduler cron;
    private final Clock clock;

    private EntsoeConfiguration config = new EntsoeConfiguration();
    private EntsoeDocumentParser parser = new EntsoeDocumentParser();
    private TreeMap<Instant, SpotPrice> priceMap = new TreeMap<>();
    private Instant pricesEnd = Instant.MIN;
    private @Nullable ScheduledCompletableFuture<?> cronDaily;
    private @Nullable ScheduledFuture<?> retryJob;
    private @Nullable Duration targetDuration;
    /** Identifies the time between initialize and dispose, results of a refresh from another session are discarded */
    private @Nullable Object session;
    private boolean refreshRunning = false;

    public EntsoeHandler(final Thing thing, final HttpClient httpClient, TimeZoneProvider timeZoneProvider,
            CronScheduler cron) {
        this(thing, new EntsoeClient(httpClient), timeZoneProvider, cron, Clock.systemDefaultZone());
    }

    EntsoeHandler(final Thing thing, final EntsoeClient client, TimeZoneProvider timeZoneProvider, CronScheduler cron,
            Clock clock) {
        super(thing);
        this.timeZoneProvider = timeZoneProvider;
        this.client = client;
        this.cron = cron;
        this.clock = clock;
    }

    @Override
    public void dispose() {
        ScheduledFuture<?> refreshJob;
        synchronized (this) {
            session = null;
            refreshRunning = false;
            refreshJob = this.retryJob;
            this.retryJob = null;
            parser = new EntsoeDocumentParser();
            priceMap = new TreeMap<>();
            pricesEnd = Instant.MIN;
        }
        ScheduledCompletableFuture<?> cronDaily = this.cronDaily;
        if (cronDaily != null) {
            cronDaily.cancel(true);
            this.cronDaily = null;
        }
        if (refreshJob != null) {
            refreshJob.cancel(true);
        }
        targetDuration = null;
        super.dispose();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.trace("handleCommand(channelUID:{}, command:{})", channelUID.getAsString(), command.toFullString());
        if (command instanceof RefreshType) {
            // update channels with cached data
            updateChannels();
        }
    }

    @Override
    public void initialize() {
        config = getConfigAs(EntsoeConfiguration.class);
        if (!checkConfig()) {
            return;
        }
        updateStatus(ThingStatus.UNKNOWN);
        synchronized (this) {
            session = new Object();
        }
        scheduler.execute(this::refreshPrices);
        // calculate local hour for cron scheduling
        ZonedDateTime nowCET = ZonedDateTime.now(ZoneId.of("CET")).withHour(config.spotPricesAvailableCetHour);
        int cronHour = nowCET.withZoneSameInstant(timeZoneProvider.getTimeZone()).getHour();
        logger.info("Schedule cron with pattern {}", String.format(CRON_DAILY_AT, cronHour));
        cronDaily = cron.schedule(this::refreshPrices, String.format(CRON_DAILY_AT, cronHour));
    }

    private boolean checkConfig() {
        if (config.securityToken.isBlank() || config.area.isBlank()) {
            handleConfigError("Security token or area is not configured");
            return false;
        }
        if (!config.resolution.isBlank()) {
            try {
                targetDuration = Duration.parse(config.resolution);
            } catch (DateTimeParseException e) {
                handleConfigError("Resolution " + config.resolution + " is not a valid ISO-8601 duration");
                return false;
            }
        }
        return true;
    }

    private void refreshPrices() {
        Object refreshSession = beginRefresh();
        if (refreshSession == null) {
            return;
        }
        EntsoeDocumentParser response = null;
        boolean publish = false;
        try {
            response = fetchNewPrices();
            if (isActive(refreshSession)) {
                updateStatus(ThingStatus.ONLINE);
            }
        } catch (EntsoeResponseException e) {
            if (isActive(refreshSession)) {
                handleResponseError(e.getMessage());
            }
        } catch (EntsoeConfigurationException e) {
            if (isActive(refreshSession)) {
                handleConfigError(e.getMessage());
            }
        } finally {
            publish = finishRefresh(refreshSession, response);
        }
        if (publish) {
            updateChannels();
        }
    }

    /**
     * Claim the refresh, so that the daily cron job and a retry never run at the same time.
     *
     * @return the current session, or null if no refresh shall be done
     */
    private synchronized @Nullable Object beginRefresh() {
        Object currentSession = session;
        if (currentSession == null || refreshRunning || !shouldFetchNewPrices()) {
            return null;
        }
        refreshRunning = true;
        return currentSession;
    }

    /**
     * Store the received prices and schedule a retry as long as the day-ahead prices are missing.
     *
     * @param refreshSession session in which the refresh was started
     * @param response valid response, or null if the request failed
     * @return true if the prices shall be published
     */
    private synchronized boolean finishRefresh(Object refreshSession, @Nullable EntsoeDocumentParser response) {
        if (!isActive(refreshSession)) {
            return false;
        }
        refreshRunning = false;
        boolean wasCurrent = hasCurrentPrices();
        if (response != null) {
            String sequence = response.getSequences().firstKey();
            parser = response;
            priceMap = response.getPriceMap(sequence);
            pricesEnd = response.getEndTime(sequence);
            logger.debug("Fetched {} price entries until {}", priceMap.size(), pricesEnd);
        }
        // a retry can still be pending if this refresh was started by the cron job
        ScheduledFuture<?> pendingRetry = retryJob;
        if (pendingRetry != null) {
            pendingRetry.cancel(false);
            retryJob = null;
        }
        boolean dayAheadAvailable = dayAheadCheck();
        if (!dayAheadAvailable) {
            retryJob = scheduler.schedule(this::refreshPrices, 1, TimeUnit.MINUTES);
        }
        // without day-ahead prices only publish if the response restores the prices for the current time
        return response != null && (dayAheadAvailable || (!wasCurrent && hasCurrentPrices()));
    }

    private synchronized boolean isActive(Object refreshSession) {
        return refreshSession.equals(session);
    }

    private boolean shouldFetchNewPrices() {
        boolean currentPrices = hasCurrentPrices();
        int hour = clock.instant().atZone(timeZoneProvider.getTimeZone()).getHour();
        logger.debug("Fetch new prices? Current={} Hour{}<={}", currentPrices, config.spotPricesAvailableCetHour, hour);
        // keep retrying after midnight if the cached prices do not cover the current time anymore
        return !currentPrices || config.spotPricesAvailableCetHour <= hour;
    }

    private boolean hasCurrentPrices() {
        Instant now = clock.instant();
        return priceMap.floorEntry(now) != null && now.isBefore(pricesEnd);
    }

    private void updateChannels() {
        EntsoeDocumentParser currentParser;
        TreeMap<Instant, SpotPrice> currentPriceMap;
        boolean dayAheadAvailable;
        synchronized (this) {
            currentParser = parser;
            currentPriceMap = priceMap;
            dayAheadAvailable = dayAheadCheck();
        }
        if (currentPriceMap.isEmpty()) {
            return;
        }
        sendTimeSeries(EntsoeBindingConstants.CHANNEL_SPOT_PRICE, getTimeseries(currentParser, currentPriceMap));
        if (dayAheadAvailable) {
            triggerChannel(EntsoeBindingConstants.CHANNEL_TRIGGER_PRICES_RECEIVED);
        }
    }

    private EntsoeDocumentParser fetchNewPrices() throws EntsoeResponseException, EntsoeConfigurationException {
        logger.debug("Fetching new prices from {} to {}", queryStartTime(), queryEndTime());
        EntsoeRequest request = new EntsoeRequest(config.securityToken, config.area, queryStartTime(), queryEndTime());
        EntsoeDocumentParser response = new EntsoeDocumentParser(client.doGetRequest(request, config.requestTimeout));
        if (!response.isValid()) {
            throw new EntsoeResponseException(String.valueOf(response.getFailureReason()));
        }
        if (response.getPriceMap(response.getSequences().firstKey()).isEmpty()) {
            throw new EntsoeResponseException("No prices found in response");
        }
        return response;
    }

    private Instant calculateQueryTime(int daysOffset) {
        return LocalDate.now(clock).plusDays(daysOffset).atStartOfDay(timeZoneProvider.getTimeZone()).toInstant();
    }

    private Instant queryStartTime() {
        return calculateQueryTime(-config.historicDays);
    }

    private Instant queryEndTime() {
        return calculateQueryTime(2);
    }

    private boolean dayAheadCheck() {
        boolean dayAheadAvailable = clock.instant().plus(1, ChronoUnit.DAYS).isBefore(pricesEnd);
        logger.debug("Day-ahead check: {}", dayAheadAvailable);
        return dayAheadAvailable;
    }

    private TimeSeries getTimeseries(EntsoeDocumentParser parser, TreeMap<Instant, SpotPrice> priceMap) {
        logger.debug("Get TimeSeries for {} entries and target duration {}", priceMap.size(), targetDuration);
        TimeSeries timeSeries = new TimeSeries(EntsoeBindingConstants.TIMESERIES_POLICY);
        TreeMap<Instant, SpotPrice> deliveryMap = priceMap;
        Duration resolution = targetDuration;
        if (resolution != null) {
            try {
                deliveryMap = parser.transform(parser.getSequences().firstKey(), resolution);
            } catch (EntsoeResponseException e) {
                handleResponseError(e.getMessage());
            }
        }
        for (Map.Entry<Instant, SpotPrice> entry : deliveryMap.entrySet()) {
            timeSeries.add(entry.getKey(), entry.getValue().getState());
        }
        logger.debug("TimeSeries from {} to {}", timeSeries.getBegin(), timeSeries.getEnd());
        return timeSeries;
    }

    private void handleConfigError(@Nullable String message) {
        updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, message);
    }

    private void handleResponseError(@Nullable String message) {
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, message);
    }
}
