/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.energidataservice.internal.provider;

import static org.openhab.binding.energidataservice.internal.EnergiDataServiceBindingConstants.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.energidataservice.internal.ApiController;
import org.openhab.binding.energidataservice.internal.api.ChargeType;
import org.openhab.binding.energidataservice.internal.api.Dataset;
import org.openhab.binding.energidataservice.internal.api.DateQueryParameter;
import org.openhab.binding.energidataservice.internal.api.DateQueryParameterType;
import org.openhab.binding.energidataservice.internal.api.GlobalLocationNumber;
import org.openhab.binding.energidataservice.internal.api.dto.DatahubPricelistRecord;
import org.openhab.binding.energidataservice.internal.api.dto.DayAheadPriceRecord;
import org.openhab.binding.energidataservice.internal.api.dto.ElspotpriceRecord;
import org.openhab.binding.energidataservice.internal.exception.DataServiceException;
import org.openhab.binding.energidataservice.internal.provider.cache.DatahubPriceSubscriptionCache;
import org.openhab.binding.energidataservice.internal.provider.cache.ElectricityPriceSubscriptionCache;
import org.openhab.binding.energidataservice.internal.provider.cache.SpotPriceSubscriptionCache;
import org.openhab.binding.energidataservice.internal.provider.cache.SubscriptionDataCache;
import org.openhab.binding.energidataservice.internal.provider.listener.ElectricityPriceListener;
import org.openhab.binding.energidataservice.internal.provider.subscription.DatahubPriceSubscription;
import org.openhab.binding.energidataservice.internal.provider.subscription.ElectricityPriceSubscription;
import org.openhab.binding.energidataservice.internal.provider.subscription.SpotPriceSubscription;
import org.openhab.binding.energidataservice.internal.provider.subscription.Subscription;
import org.openhab.binding.energidataservice.internal.retry.RetryPolicyFactory;
import org.openhab.binding.energidataservice.internal.retry.RetryStrategy;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.scheduler.Scheduler;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link ElectricityPriceProvider} is responsible for fetching electricity
 * prices and providing them to subscribed listeners.
 *
 * @author Jacob Laursen - Initial contribution
 */
@NonNullByDefault
@Component(service = ElectricityPriceProvider.class)
public class ElectricityPriceProvider extends AbstractProvider<ElectricityPriceListener> {

    private final Logger logger = LoggerFactory.getLogger(ElectricityPriceProvider.class);
    private final TimeZoneProvider timeZoneProvider;
    private final Scheduler scheduler;
    private final ApiController apiController;
    private final Map<Subscription, SubscriptionDataCache<?>> subscriptionDataCaches = new ConcurrentHashMap<>();

    private @Nullable ScheduledFuture<?> refreshFuture;
    private @Nullable ScheduledFuture<?> priceUpdateFuture;
    private RetryStrategy retryPolicy = RetryPolicyFactory.initial();

    @Activate
    public ElectricityPriceProvider(final @Reference Scheduler scheduler,
            final @Reference HttpClientFactory httpClientFactory, final @Reference TimeZoneProvider timeZoneProvider) {
        this.scheduler = scheduler;
        this.timeZoneProvider = timeZoneProvider;
        this.apiController = new ApiController(httpClientFactory.getCommonHttpClient(), timeZoneProvider);
    }

    protected ElectricityPriceProvider(final Scheduler scheduler, final ApiController apiController,
            final TimeZoneProvider timeZoneProvider) {
        this.scheduler = scheduler;
        this.timeZoneProvider = timeZoneProvider;
        this.apiController = apiController;
    }

    @Deactivate
    public void deactivate() {
        stopJobs();
    }

    public void subscribe(ElectricityPriceListener listener, Subscription subscription) {
        if (!(subscription instanceof ElectricityPriceSubscription)) {
            throw new IllegalArgumentException(subscription.getClass().getName() + " is not supported");
        }
        boolean isFirstDistinctSubscription = subscribeInternal(listener, subscription);

        if (isFirstDistinctSubscription) {
            ScheduledFuture<?> refreshFuture = this.refreshFuture;
            if (refreshFuture != null) {
                refreshFuture.cancel(true);
            }
            this.refreshFuture = scheduler.at(this::refreshElectricityPrices, Instant.now());
        } else {
            publishCurrentPriceFromCache(subscription, Set.of(listener));
            publishPricesFromCache(subscription, Set.of(listener));
        }
    }

    public void unsubscribe(ElectricityPriceListener listener, Subscription subscription) {
        boolean isLastDistinctSubscription = unsubscribeInternal(listener, subscription);
        if (isLastDistinctSubscription) {
            boolean hasOtherSubscription = false;
            if (subscription instanceof SpotPriceSubscription spotPriceSubscription
                    && !spotPriceSubscription.isHourlyAverage()
                    && subscriptionToListeners.containsKey(SpotPriceSubscription
                            .of(spotPriceSubscription.getPriceArea(), spotPriceSubscription.getCurrency(), true))) {
                hasOtherSubscription = true;
                logger.trace("Not removing cache for {}, another subscription depends on it.", subscription);
            }

            if (!hasOtherSubscription) {
                logger.trace("Removing cache for {}, no remaining subscriptions depend on it.", subscription);
                subscriptionDataCaches.remove(subscription);
            }

            if (subscription instanceof SpotPriceSubscription spotPriceSubscription
                    && spotPriceSubscription.isHourlyAverage()) {
                Subscription rawSubscription = SpotPriceSubscription.of(spotPriceSubscription.getPriceArea(),
                        spotPriceSubscription.getCurrency(), false);
                if (!subscriptionToListeners.containsKey(rawSubscription)) {
                    logger.trace("Removing cache for {}, no remaining subscriptions depend on it.", rawSubscription);
                    subscriptionDataCaches.remove(rawSubscription);
                }
            }
        }

        if (subscriptionToListeners.isEmpty()) {
            logger.trace("Last subscriber, stop jobs");
            stopJobs();
        }
    }

    private void stopJobs() {
        ScheduledFuture<?> refreshFuture = this.refreshFuture;
        if (refreshFuture != null) {
            refreshFuture.cancel(true);
            this.refreshFuture = null;
        }

        ScheduledFuture<?> priceUpdateFuture = this.priceUpdateFuture;
        if (priceUpdateFuture != null) {
            priceUpdateFuture.cancel(true);
            this.priceUpdateFuture = null;
        }
    }

    private void refreshElectricityPrices() {
        RetryStrategy retryPolicy;
        boolean pricesDownloaded = false;
        Map<SpotPriceSubscription, Boolean> initialCacheFullState = new HashMap<>();
        try {
            // Track initial cache state for all spot price subscriptions to detect transitions
            for (Entry<Subscription, Set<ElectricityPriceListener>> subscriptionListener : subscriptionToListeners
                    .entrySet()) {
                if (subscriptionListener.getKey() instanceof SpotPriceSubscription spotPriceSubscription) {
                    initialCacheFullState.put(spotPriceSubscription,
                            getSpotPriceSubscriptionDataCache(spotPriceSubscription).arePricesFullyCached());
                }
            }

            for (Entry<Subscription, Set<ElectricityPriceListener>> subscriptionListener : subscriptionToListeners
                    .entrySet()) {
                Subscription subscription = subscriptionListener.getKey();
                Set<ElectricityPriceListener> listeners = subscriptionListener.getValue();

                pricesDownloaded |= downloadPricesIfNotCached(subscription);

                if (!(subscription instanceof SpotPriceSubscription)) {
                    updateCurrentPrices(subscription);
                    publishPricesFromCache(subscription, listeners);
                }
            }

            publishSpotPricesAndNotify(initialCacheFullState);
            reschedulePriceUpdateJob();

            retryPolicy = determineRetryPolicy();
        } catch (DataServiceException e) {
            publishSpotPricesAndNotify(initialCacheFullState);
            if (pricesDownloaded) {
                // Successful requests break the sequence of communication failures, even if the data is unchanged.
                this.retryPolicy = RetryPolicyFactory.initial();
            }
            if (e.getHttpStatus() != 0) {
                listenerToSubscriptions.keySet().forEach(
                        listener -> listener.onCommunicationError(HttpStatus.getCode(e.getHttpStatus()).getMessage()));
            } else {
                listenerToSubscriptions.keySet().forEach(listener -> listener.onCommunicationError(e.getMessage()));
            }
            if (e.getCause() != null) {
                logger.debug("Error retrieving prices", e);
            }
            retryPolicy = RetryPolicyFactory.fromThrowable(e);
        } catch (InterruptedException e) {
            logger.debug("Refresh job interrupted");
            Thread.currentThread().interrupt();
            return;
        }

        reschedulePriceRefreshJob(retryPolicy);
    }

    private void publishSpotPricesAndNotify(Map<SpotPriceSubscription, Boolean> initialCacheFullState) {
        // Publish all spot subscriptions before events, including shared caches filled before a later request failed.
        for (SpotPriceSubscription subscription : initialCacheFullState.keySet()) {
            Set<ElectricityPriceListener> listeners = subscriptionToListeners.get(subscription);
            if (listeners != null) {
                updateCurrentPrices(subscription);
                publishPricesFromCache(subscription, listeners);
            }
        }

        for (Entry<SpotPriceSubscription, Boolean> entry : initialCacheFullState.entrySet()) {
            SpotPriceSubscription subscription = entry.getKey();
            Set<ElectricityPriceListener> listeners = subscriptionToListeners.get(subscription);
            if (listeners != null && !entry.getValue()
                    && getSpotPriceSubscriptionDataCache(subscription).arePricesFullyCached()) {
                listeners.forEach(ElectricityPriceListener::onDayAheadAvailable);
            }
        }
    }

    private RetryStrategy determineRetryPolicy() {
        if (!hasAnySpotPriceSubscriptions()) {
            return RetryPolicyFactory.atFixedTime(DAILY_DATAHUB_REFRESH_TIME_CET, DATAHUB_TIMEZONE);
        }

        if (areSpotPricesFullyCachedForAllSubscriptions()) {
            return RetryPolicyFactory.atFixedTime(DAILY_DAY_AHEAD_REFRESH_TIME_CET, NORD_POOL_TIMEZONE);
        }

        logger.warn("Spot prices are not available, retry scheduled (see details in Thing properties)");
        return RetryPolicyFactory.whenExpectedSpotPriceDataMissing();
    }

    private boolean hasAnySpotPriceSubscriptions() {
        return getSpotPriceSubscriptions().findAny().isPresent();
    }

    private boolean areSpotPricesFullyCachedForAllSubscriptions() {
        return getSpotPriceSubscriptions()
                .allMatch(subscription -> getSpotPriceSubscriptionDataCache(subscription).arePricesFullyCached());
    }

    private Stream<SpotPriceSubscription> getSpotPriceSubscriptions() {
        return subscriptionToListeners.keySet().stream().filter(SpotPriceSubscription.class::isInstance)
                .map(SpotPriceSubscription.class::cast);
    }

    /**
     * Get current price if cached, otherwise null.
     *
     * @param subscription
     * @return current price
     */
    public @Nullable BigDecimal getCurrentPriceIfCached(Subscription subscription) {
        return getSubscriptionDataCache(subscription).get(Instant.now());
    }

    /**
     * Get prices if cached, otherwise null.
     *
     * @param subscription
     * @return Map of prices
     */
    public Map<Instant, BigDecimal> getPricesIfCached(Subscription subscription) {
        return getSubscriptionDataCache(subscription).get();
    }

    /**
     * Get all prices for given {@link Subscription}.
     * If the prices are not already cached, they will be fetched
     * from the service unless there are active listeners.
     * In that case a retry policy should already be in effect.
     *
     * @param subscription Subscription for which to get prices
     * @return Map of available prices
     * @throws InterruptedException
     * @throws DataServiceException
     */
    public Map<Instant, BigDecimal> getPrices(Subscription subscription)
            throws InterruptedException, DataServiceException {
        if (getListeners(subscription).isEmpty()) {
            logger.debug("{} has no listeners, trigger download if not cached", subscription);
            downloadPricesIfNotCached(subscription);
        }

        // If there are listeners for the subscription, do not short-circuit
        // the download flow; Just return what is already cached.
        // Method refreshElectricityPrices is responsible for downloading new
        // prices and notifying listeners when new spot proces are available.
        return getSubscriptionDataCache(subscription).get();
    }

    /**
     * PLEASE NOTE: This method should only be called when there are no listeners
     * or by {@link #refreshElectricityPrices}, because it will manage the retry
     * policy and notify listeners when new day-ahead prices are available.
     *
     * @return true if a download succeeded, including an empty or unchanged response; false for cache hits
     */
    private boolean downloadPricesIfNotCached(Subscription subscription)
            throws InterruptedException, DataServiceException {
        if (subscription instanceof SpotPriceSubscription spotPriceSubscription) {
            return downloadSpotPricesIfNotCached(spotPriceSubscription);
        } else if (subscription instanceof DatahubPriceSubscription datahubPriceSubscription) {
            return downloadTariffsIfNotCached(datahubPriceSubscription);
        }
        throw new IllegalArgumentException("Subscription " + subscription + " is not supported");
    }

    private boolean downloadSpotPricesIfNotCached(SpotPriceSubscription subscription)
            throws InterruptedException, DataServiceException {
        SpotPriceSubscriptionCache cache = getSpotPriceSubscriptionDataCache(subscription);

        if (cache.arePricesFullyCached()) {
            logger.debug("Cached spot prices still valid for {}, skipping download.", subscription);
            return false;
        }

        if (subscription.isHourlyAverage()) {
            SpotPriceSubscription rawSubscription = SpotPriceSubscription.of(subscription.getPriceArea(),
                    subscription.getCurrency(), false);
            SpotPriceSubscriptionCache rawCache = getSpotPriceSubscriptionDataCache(rawSubscription);
            if (rawCache.arePricesFullyCached()) {
                logger.debug("Recalculating cached spot prices for {}, skipping download.", subscription);
                cache.put(calculateHourlyAverages(rawCache.get()));
                return false;
            }
        }

        DateQueryParameter start;
        if (cache.areHistoricPricesCached()) {
            start = DateQueryParameter.of(DateQueryParameterType.UTC_NOW);
        } else {
            start = DateQueryParameter.of(DateQueryParameterType.UTC_NOW,
                    Duration.ofHours(-ElectricityPriceSubscriptionCache.NUMBER_OF_HISTORIC_HOURS));
        }

        return downloadSpotPrices(subscription, start);
    }

    private boolean downloadSpotPrices(SpotPriceSubscription subscription, DateQueryParameter start)
            throws InterruptedException, DataServiceException {
        SpotPriceSubscriptionCache cache = getSpotPriceSubscriptionDataCache(subscription);

        Map<String, String> properties = new HashMap<>();
        try {
            if (getDayAheadDataset() == Dataset.SpotPrices) {
                ElspotpriceRecord[] spotPriceRecords = apiController.getSpotPrices(subscription.getPriceArea(),
                        subscription.getCurrency(), start, DateQueryParameter.EMPTY, properties);
                cache.put(spotPriceRecords);
            } else {
                SpotPriceSubscription rawSubscription = SpotPriceSubscription.of(subscription.getPriceArea(),
                        subscription.getCurrency(), false);
                SpotPriceSubscriptionCache rawCache = getSpotPriceSubscriptionDataCache(rawSubscription);
                DayAheadPriceRecord[] dayAheadRecords = apiController.getDayAheadPrices(subscription.getPriceArea(),
                        subscription.getCurrency(), start, DateQueryParameter.EMPTY, properties);
                rawCache.put(dayAheadRecords);
                if (subscription.isHourlyAverage()) {
                    logger.debug("Recalculating spot prices for {}, after downloading day-ahead prices.", subscription);
                    cache.put(calculateHourlyAverages(rawCache.get()));
                }
            }
        } finally {
            listenerToSubscriptions.keySet().forEach(listener -> listener.onPropertiesUpdated(properties));
        }
        return true;
    }

    private boolean downloadTariffsIfNotCached(DatahubPriceSubscription subscription)
            throws InterruptedException, DataServiceException {
        GlobalLocationNumber globalLocationNumber = subscription.getGlobalLocationNumber();
        if (globalLocationNumber.isEmpty()) {
            return false;
        }
        DatahubPriceSubscriptionCache cache = getDatahubPriceSubscriptionDataCache(subscription);
        if (cache.areTariffsValidTomorrow() || cache.wereTariffsFetchedThisPeriod()) {
            logger.debug("Tariffs of type {} still valid or already fetched this refresh period, skipping download.",
                    subscription.getDatahubTariff());
            cache.update();
            return false;
        }

        return downloadTariffs(subscription);
    }

    private boolean downloadTariffs(DatahubPriceSubscription subscription)
            throws InterruptedException, DataServiceException {
        GlobalLocationNumber globalLocationNumber = subscription.getGlobalLocationNumber();
        if (globalLocationNumber.isEmpty()) {
            return false;
        }
        DatahubPriceSubscriptionCache cache = getDatahubPriceSubscriptionDataCache(subscription);
        cache.put(downloadPriceLists(subscription));
        return true;
    }

    private Collection<DatahubPricelistRecord> downloadPriceLists(DatahubPriceSubscription subscription)
            throws InterruptedException, DataServiceException {
        Map<String, String> properties = new HashMap<>();
        try {
            return apiController.getDatahubPriceLists(subscription.getGlobalLocationNumber(), ChargeType.Tariff,
                    subscription.getFilter(), properties);
        } finally {
            listenerToSubscriptions.keySet().forEach(listener -> listener.onPropertiesUpdated(properties));
        }
    }

    private SpotPriceSubscriptionCache getSpotPriceSubscriptionDataCache(Subscription subscription) {
        if (!(subscription instanceof SpotPriceSubscription)) {
            throw new IllegalArgumentException("Invalid cache requested for subscription " + subscription);
        }
        SubscriptionDataCache<?> dataCache = getSubscriptionDataCache(subscription);
        if (dataCache instanceof SpotPriceSubscriptionCache spotPriceSubscriptionCache) {
            return spotPriceSubscriptionCache;
        }

        throw new IllegalArgumentException("Unexpected cache for subscription " + subscription);
    }

    private DatahubPriceSubscriptionCache getDatahubPriceSubscriptionDataCache(Subscription subscription) {
        if (!(subscription instanceof DatahubPriceSubscription)) {
            throw new IllegalArgumentException("Invalid cache requested for subscription " + subscription);
        }
        SubscriptionDataCache<?> dataCache = getSubscriptionDataCache(subscription);
        if (dataCache instanceof DatahubPriceSubscriptionCache datahubPriceSubscriptionCache) {
            return datahubPriceSubscriptionCache;
        }

        throw new IllegalArgumentException("Unexpected cache for subscription " + subscription);
    }

    private SubscriptionDataCache<?> getSubscriptionDataCache(Subscription subscription) {
        SubscriptionDataCache<?> dataCache = subscriptionDataCaches.get(subscription);
        if (dataCache != null) {
            return dataCache;
        }
        if (subscription instanceof SpotPriceSubscription spotPriceSubscription) {
            dataCache = new SpotPriceSubscriptionCache(spotPriceSubscription);
        } else if (subscription instanceof DatahubPriceSubscription) {
            dataCache = new DatahubPriceSubscriptionCache();
        } else {
            throw new IllegalArgumentException("No supported cache for subscription " + subscription);
        }
        subscriptionDataCaches.put(subscription, dataCache);

        return dataCache;
    }

    private Duration getDayAheadResolution() {
        return getDayAheadDataset() == Dataset.SpotPrices ? Duration.ofHours(1) : Duration.ofMinutes(15);
    }

    private Dataset getDayAheadDataset() {
        return Instant.now().isBefore(DAY_AHEAD_TRANSITION_DATE.atTime(DAILY_DAY_AHEAD_REFRESH_TIME_CET)
                .atZone(NORD_POOL_TIMEZONE).toInstant()) ? Dataset.SpotPrices : Dataset.DayAheadPrices;
    }

    private void publishPricesFromCache(Subscription subscription, Set<ElectricityPriceListener> listeners) {
        if (subscription instanceof SpotPriceSubscription spotPriceSubscription) {
            SpotPriceSubscriptionCache cache = getSpotPriceSubscriptionDataCache(subscription);
            listeners.forEach(listener -> listener.onSpotPrices(cache.get(), spotPriceSubscription.getCurrency()));
        } else if (subscription instanceof DatahubPriceSubscription datahubPriceSubscription) {
            DatahubPriceSubscriptionCache cache = getDatahubPriceSubscriptionDataCache(subscription);
            listeners.forEach(listener -> listener.onTariffs(datahubPriceSubscription.getDatahubTariff(), cache.get()));
        }
    }

    private void updatePricesForAllSubscriptions() {
        subscriptionToListeners.keySet().stream().forEach(this::updateCurrentPrices);

        // Clean up caches not directly related to listener subscriptions, e.g. from Thing
        // actions when having no linked channels.
        subscriptionDataCaches.entrySet().stream().filter(entry -> !subscriptionToListeners.containsKey(entry.getKey()))
                .forEach(entry -> entry.getValue().flush());

        reschedulePriceUpdateJob();
    }

    private void updateCurrentPrices(Subscription subscription) {
        getSubscriptionDataCache(subscription).flush();
        publishCurrentPriceFromCache(subscription, getListeners(subscription));
    }

    private void publishCurrentPriceFromCache(Subscription subscription, Set<ElectricityPriceListener> listeners) {
        BigDecimal currentPrice = getSubscriptionDataCache(subscription).get(Instant.now());
        if (subscription instanceof SpotPriceSubscription spotPriceSubscription) {
            listeners.forEach(
                    listener -> listener.onCurrentSpotPrice(currentPrice, spotPriceSubscription.getCurrency()));
        } else if (subscription instanceof DatahubPriceSubscription datahubPriceSubscription) {
            listeners.forEach(
                    listener -> listener.onCurrentTariff(datahubPriceSubscription.getDatahubTariff(), currentPrice));
        }
    }

    private void reschedulePriceUpdateJob() {
        ScheduledFuture<?> priceUpdateJob = this.priceUpdateFuture;
        if (priceUpdateJob != null) {
            // Do not interrupt ourselves.
            priceUpdateJob.cancel(false);
            this.priceUpdateFuture = null;
        }

        // Calculate time until the next multiple of the resolution
        Instant now = Instant.now();
        long resolutionMillis = getDayAheadResolution().toMillis();
        long elapsedMillis = Duration.between(Instant.EPOCH, now).toMillis();
        long nextMillis = ((elapsedMillis / resolutionMillis) + 1) * resolutionMillis;
        Instant nextUpdate = Instant.EPOCH.plusMillis(nextMillis);

        this.priceUpdateFuture = scheduler.at(this::updatePricesForAllSubscriptions, nextUpdate);
        logger.debug("Price update job rescheduled at {}", nextUpdate);
    }

    private void reschedulePriceRefreshJob(RetryStrategy retryPolicy) {
        // Preserve state of previous retry policy when configuration is the same.
        if (!retryPolicy.equals(this.retryPolicy)) {
            this.retryPolicy = retryPolicy;
        }

        ScheduledFuture<?> refreshJob = this.refreshFuture;

        long secondsUntilNextRefresh = this.retryPolicy.getDuration().getSeconds();
        Instant timeOfNextRefresh = Instant.now().plusSeconds(secondsUntilNextRefresh);
        this.refreshFuture = scheduler.at(this::refreshElectricityPrices, timeOfNextRefresh);
        logger.debug("Price refresh job rescheduled in {} seconds: {}", secondsUntilNextRefresh, timeOfNextRefresh);
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern(PROPERTY_DATETIME_FORMAT);
        String nextCall = LocalDateTime.ofInstant(timeOfNextRefresh, timeZoneProvider.getTimeZone())
                .truncatedTo(ChronoUnit.SECONDS).format(formatter);
        Map<String, String> propertyMap = Map.of(PROPERTY_NEXT_CALL, nextCall);
        listenerToSubscriptions.keySet().forEach(listener -> listener.onPropertiesUpdated(propertyMap));

        if (refreshJob != null) {
            refreshJob.cancel(true);
        }
    }

    public static Map<Instant, BigDecimal> calculateHourlyAverages(Map<Instant, BigDecimal> quarterHourlyPrices) {
        Map<Instant, List<BigDecimal>> groupedByHour = quarterHourlyPrices.entrySet().stream()
                .collect(Collectors.groupingBy(e -> e.getKey().truncatedTo(ChronoUnit.HOURS), TreeMap::new,
                        Collectors.mapping(Map.Entry::getValue, Collectors.toList())));

        Map<Instant, BigDecimal> hourlyAverages = new TreeMap<>();

        for (Map.Entry<Instant, List<BigDecimal>> entry : groupedByHour.entrySet()) {
            List<BigDecimal> prices = entry.getValue();

            // Expect exactly 4 quarter-hour values
            if (prices.size() == 4) {
                BigDecimal avg = average(prices);
                if (avg != null) {
                    hourlyAverages.put(entry.getKey(), avg);
                }
            }
        }

        return hourlyAverages;
    }

    private static @Nullable BigDecimal average(List<@Nullable BigDecimal> values) {
        List<BigDecimal> nonNulls = values.stream().filter(Objects::nonNull).toList();
        if (nonNulls.size() != 4) {
            return null;
        }
        BigDecimal sum = nonNulls.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return sum.divide(BigDecimal.valueOf(nonNulls.size()), RoundingMode.HALF_UP);
    }
}
