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
package org.openhab.binding.energidataservice.internal.provider;

import static org.hamcrest.CoreMatchers.*;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.energidataservice.internal.EnergiDataServiceBindingConstants.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.energidataservice.internal.ApiController;
import org.openhab.binding.energidataservice.internal.DatahubTariff;
import org.openhab.binding.energidataservice.internal.api.ChargeType;
import org.openhab.binding.energidataservice.internal.api.DateQueryParameter;
import org.openhab.binding.energidataservice.internal.api.GlobalLocationNumber;
import org.openhab.binding.energidataservice.internal.api.dto.DatahubPricelistRecord;
import org.openhab.binding.energidataservice.internal.api.dto.DayAheadPriceRecord;
import org.openhab.binding.energidataservice.internal.api.dto.ElspotpriceRecord;
import org.openhab.binding.energidataservice.internal.api.filter.DatahubTariffFilterFactory;
import org.openhab.binding.energidataservice.internal.exception.DataServiceException;
import org.openhab.binding.energidataservice.internal.exception.DataServiceRateLimitException;
import org.openhab.binding.energidataservice.internal.provider.cache.ElectricityPriceSubscriptionCache;
import org.openhab.binding.energidataservice.internal.provider.listener.ElectricityPriceListener;
import org.openhab.binding.energidataservice.internal.provider.subscription.DatahubPriceSubscription;
import org.openhab.binding.energidataservice.internal.provider.subscription.SpotPriceSubscription;
import org.openhab.binding.energidataservice.internal.provider.subscription.Subscription;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.scheduler.ScheduledCompletableFuture;
import org.openhab.core.scheduler.Scheduler;
import org.openhab.core.scheduler.SchedulerRunnable;

/**
 * Tests for {@link ElectricityPriceProvider}.
 * 
 * @author Jacob Laursen - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class ElectricityPriceProviderTest {

    private @Mock @NonNullByDefault({}) Scheduler scheduler;
    private @Mock @NonNullByDefault({}) ApiController apiController;
    private @Mock @NonNullByDefault({}) TimeZoneProvider timeZoneProvider;
    private @Mock @NonNullByDefault({}) MockedListener listener1;
    private @Mock @NonNullByDefault({}) MockedListener listener2;
    private @NonNullByDefault({}) ElectricityPriceProvider provider;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        ScheduledCompletableFuture<@Nullable Void> futureMock = (ScheduledCompletableFuture<@Nullable Void>) mock(
                ScheduledCompletableFuture.class);
        when(scheduler.at(any(SchedulerRunnable.class), any(Instant.class))).thenReturn(futureMock);
        provider = new ElectricityPriceProvider(scheduler, apiController, timeZoneProvider);
    }

    @AfterEach
    void teardown() {
        provider.unsubscribe(listener1);
        provider.unsubscribe(listener2);
    }

    @ParameterizedTest
    @CsvSource({ "1,0,0,0,0.25", "-1,0,0,0,-0.25", "0.1,0.2,0.3,0.5,0.275" })
    void hourlyAveragesPreservePrecision(String first, String second, String third, String fourth, String expected) {
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        Map<Instant, BigDecimal> prices = Map.of(start, new BigDecimal(first), start.plusSeconds(900),
                new BigDecimal(second), start.plusSeconds(1800), new BigDecimal(third), start.plusSeconds(2700),
                new BigDecimal(fourth));

        assertThat(ElectricityPriceProvider.calculateHourlyAverages(prices),
                is(Map.of(start, new BigDecimal(expected))));
    }

    @Test
    void subscribeDuplicateRegistrationThrowsIllegalArgumentException() {
        provider.subscribe(listener1, SpotPriceSubscription.of("DK1", Currency.getInstance("DKK")));

        assertThrows(IllegalArgumentException.class, () -> {
            provider.subscribe(listener1, SpotPriceSubscription.of("DK1", Currency.getInstance("DKK")));
        });
    }

    @Test
    void subscribeFirstSubscriptionSchedulesRefreshJob() {
        provider.subscribe(listener1, SpotPriceSubscription.of("DK1", Currency.getInstance("DKK")));
        verify(scheduler, times(1)).at(any(SchedulerRunnable.class), any(Instant.class));
    }

    @Test
    void subscribeSecondSubscriptionReschedulesRefreshJob() {
        provider.subscribe(listener1, SpotPriceSubscription.of("DK1", Currency.getInstance("DKK")));
        provider.subscribe(listener1, SpotPriceSubscription.of("DK1", Currency.getInstance("EUR")));
        verify(scheduler, times(2)).at(any(SchedulerRunnable.class), any(Instant.class));
    }

    @Test
    void subscribeSecondSubscriptionFromOtherListenerReschedulesRefreshJob() {
        provider.subscribe(listener1, SpotPriceSubscription.of("DK1", Currency.getInstance("DKK")));
        provider.subscribe(listener2, SpotPriceSubscription.of("DK1", Currency.getInstance("EUR")));
        verify(scheduler, times(2)).at(any(SchedulerRunnable.class), any(Instant.class));
    }

    @Test
    void subscribeSecondSameSubscriptionFromOtherListenerDoesNotScheduleRefreshJob() {
        provider.subscribe(listener1, SpotPriceSubscription.of("DK1", Currency.getInstance("DKK")));
        provider.subscribe(listener2, SpotPriceSubscription.of("DK1", Currency.getInstance("DKK")));
        verify(scheduler, times(1)).at(any(SchedulerRunnable.class), any(Instant.class));
    }

    @Test
    void subscribeAfterUnsubscribeSchedulesRefreshJobAgain() {
        Subscription subscription = SpotPriceSubscription.of("DK1", Currency.getInstance("DKK"));
        provider.subscribe(listener1, subscription);
        provider.unsubscribe(listener1, subscription);
        provider.subscribe(listener1, subscription);
        verify(scheduler, times(2)).at(any(SchedulerRunnable.class), any(Instant.class));
    }

    @Test
    void unsubscribeUnknownSubscriptionThrowsIllegalArgumentException() {
        assertThrows(IllegalArgumentException.class, () -> {
            provider.unsubscribe(listener1, SpotPriceSubscription.of("DK1", Currency.getInstance("DKK")));
        });
    }

    @Test
    void getPricesDownloadsPricesWhenNotCachedAndHavingNoListeners()
            throws InterruptedException, TimeoutException, ExecutionException, DataServiceException {
        when(apiController.getSpotPrices(any(String.class), any(Currency.class), any(DateQueryParameter.class),
                any(DateQueryParameter.class), ArgumentMatchers.<Map<String, String>> any()))
                .thenReturn(new ElspotpriceRecord[] {});
        when(apiController.getDayAheadPrices(any(String.class), any(Currency.class), any(DateQueryParameter.class),
                any(DateQueryParameter.class), ArgumentMatchers.<Map<String, String>> any()))
                .thenReturn(new DayAheadPriceRecord[] {});
        provider.getPrices(SpotPriceSubscription.of("DK1", Currency.getInstance("DKK")));
        if (Instant.now().isAfter(DAY_AHEAD_TRANSITION_DATE.atStartOfDay(NORD_POOL_TIMEZONE).toInstant())) {
            verify(apiController).getDayAheadPrices(eq("DK1"), eq(Currency.getInstance("DKK")),
                    any(DateQueryParameter.class), any(DateQueryParameter.class), anyMap());
        } else {
            verify(apiController).getSpotPrices(eq("DK1"), eq(Currency.getInstance("DKK")),
                    any(DateQueryParameter.class), any(DateQueryParameter.class), anyMap());
        }
    }

    @Test
    void getPricesDoesNotDownloadPricesWhenNotCachedAndHavingListeners()
            throws InterruptedException, TimeoutException, ExecutionException, DataServiceException {
        when(apiController.getSpotPrices(any(String.class), any(Currency.class), any(DateQueryParameter.class),
                any(DateQueryParameter.class), ArgumentMatchers.<Map<String, String>> any()))
                .thenReturn(new ElspotpriceRecord[] {});
        Subscription subscription = SpotPriceSubscription.of("DK1", Currency.getInstance("DKK"));
        provider.subscribe(listener1, subscription);
        provider.getPrices(SpotPriceSubscription.of("DK1", Currency.getInstance("DKK")));
        verify(apiController, never()).getSpotPrices(eq("DK1"), eq(Currency.getInstance("DKK")),
                any(DateQueryParameter.class), any(DateQueryParameter.class), anyMap());
        verify(apiController, never()).getDayAheadPrices(eq("DK1"), eq(Currency.getInstance("DKK")),
                any(DateQueryParameter.class), any(DateQueryParameter.class), anyMap());
    }

    @Test
    void emptyTariffsAreNotDownloadedAgain() throws InterruptedException, DataServiceException {
        DatahubPriceSubscription subscription = DatahubPriceSubscription.of(DatahubTariff.REDUCED_ELECTRICITY_TAX,
                GlobalLocationNumber.of("5790000432752"), DatahubTariffFilterFactory.getReducedElectricityTax());
        when(apiController.getDatahubPriceLists(eq(subscription.getGlobalLocationNumber()), eq(ChargeType.Tariff),
                eq(subscription.getFilter()), anyMap())).thenReturn(List.of());

        Clock clock = Clock.fixed(Instant.parse("2024-09-30T06:00:00Z"), DATAHUB_TIMEZONE);
        try (MockedStatic<Clock> clocks = mockStatic(Clock.class, CALLS_REAL_METHODS)) {
            clocks.when(Clock::systemDefaultZone).thenReturn(clock);
            provider.getPrices(subscription);
            provider.getPrices(subscription);

            verify(apiController).getDatahubPriceLists(eq(subscription.getGlobalLocationNumber()),
                    eq(ChargeType.Tariff), eq(subscription.getFilter()), anyMap());
        }
    }

    @Test
    void failedTariffDownloadCanBeRetried() throws InterruptedException, DataServiceException {
        DatahubPriceSubscription subscription = DatahubPriceSubscription.of(DatahubTariff.REDUCED_ELECTRICITY_TAX,
                GlobalLocationNumber.of("5790000432752"), DatahubTariffFilterFactory.getReducedElectricityTax());
        when(apiController.getDatahubPriceLists(eq(subscription.getGlobalLocationNumber()), eq(ChargeType.Tariff),
                eq(subscription.getFilter()), anyMap()))
                .thenThrow(new DataServiceException("Rate limit is exceeded. Try again in 60 seconds.", 429))
                .thenReturn(List.of());

        Clock clock = Clock.fixed(Instant.parse("2024-09-30T06:00:00Z"), DATAHUB_TIMEZONE);
        try (MockedStatic<Clock> clocks = mockStatic(Clock.class, CALLS_REAL_METHODS)) {
            clocks.when(Clock::systemDefaultZone).thenReturn(clock);
            assertThrows(DataServiceException.class, () -> provider.getPrices(subscription));
            provider.getPrices(subscription);
            provider.getPrices(subscription);

            verify(apiController, times(2)).getDatahubPriceLists(eq(subscription.getGlobalLocationNumber()),
                    eq(ChargeType.Tariff), eq(subscription.getFilter()), anyMap());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "2024-09-30T07:30:00Z", "2024-09-30T11:00:00Z" })
    void scheduledRefreshDownloadsReplacementsAfterEarlyFetch(String refreshTime) throws Exception {
        Clock clock = mock(Clock.class);
        when(clock.withZone(DATAHUB_TIMEZONE)).thenReturn(clock);
        when(clock.getZone()).thenReturn(DATAHUB_TIMEZONE);
        when(clock.instant()).thenReturn(Instant.parse("2024-09-30T06:00:00Z"));
        when(timeZoneProvider.getTimeZone()).thenReturn(DATAHUB_TIMEZONE);
        DatahubPriceSubscription subscription = DatahubPriceSubscription.of(DatahubTariff.REDUCED_ELECTRICITY_TAX,
                GlobalLocationNumber.of("5790000432752"), DatahubTariffFilterFactory.getReducedElectricityTax());
        LocalDateTime today = LocalDateTime.parse("2024-09-30T00:00:00");
        DatahubPricelistRecord expiring = new DatahubPricelistRecord(today, today.plusDays(1), "CD", BigDecimal.ONE,
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE,
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE,
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE,
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE);
        DatahubPricelistRecord replacement = new DatahubPricelistRecord(today.plusDays(1), today.plusDays(2), "CD",
                BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN,
                BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN,
                BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN,
                BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN);
        when(apiController.getDatahubPriceLists(eq(subscription.getGlobalLocationNumber()), eq(ChargeType.Tariff),
                eq(subscription.getFilter()), anyMap())).thenReturn(List.of(expiring))
                .thenReturn(List.of(expiring, replacement));

        try (MockedStatic<Clock> clocks = mockStatic(Clock.class, CALLS_REAL_METHODS)) {
            clocks.when(Clock::systemDefaultZone).thenReturn(clock);
            provider.subscribe(listener1, subscription);
            ArgumentCaptor<SchedulerRunnable> jobs = ArgumentCaptor.forClass(SchedulerRunnable.class);
            verify(scheduler).at(jobs.capture(), any(Instant.class));
            jobs.getValue().run();

            verify(scheduler, times(3)).at(jobs.capture(), any(Instant.class));
            SchedulerRunnable refresh = jobs.getValue();
            refresh.run();
            verify(apiController).getDatahubPriceLists(eq(subscription.getGlobalLocationNumber()),
                    eq(ChargeType.Tariff), eq(subscription.getFilter()), anyMap());

            when(clock.instant()).thenReturn(Instant.parse(refreshTime));
            refresh.run();
            refresh.run();
            verify(apiController, times(2)).getDatahubPriceLists(eq(subscription.getGlobalLocationNumber()),
                    eq(ChargeType.Tariff), eq(subscription.getFilter()), anyMap());
            assertThat(provider.getPricesIfCached(subscription)
                    .get(today.plusDays(1).atZone(DATAHUB_TIMEZONE).toInstant()), is(BigDecimal.TEN));
        }
    }

    @Test
    void successfulTariffDownloadResetsCommunicationBackoffButCacheHitDoesNot() throws Exception {
        Instant now = Instant.parse("2026-12-30T14:00:00Z");
        Clock clock = Clock.fixed(now, DATAHUB_TIMEZONE);
        when(timeZoneProvider.getTimeZone()).thenReturn(DATAHUB_TIMEZONE);
        DataServiceRateLimitException rateLimit = new DataServiceRateLimitException("Rate limited",
                Duration.ofSeconds(60));
        when(apiController.getDatahubPriceLists(any(GlobalLocationNumber.class), eq(ChargeType.Tariff), any(),
                anyMap())).thenThrow(rateLimit).thenThrow(rateLimit).thenReturn(List.of()).thenThrow(rateLimit);

        try (MockedStatic<Clock> clocks = mockStatic(Clock.class, CALLS_REAL_METHODS);
                MockedStatic<Instant> instants = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
            clocks.when(Clock::systemDefaultZone).thenReturn(clock);
            instants.when(Instant::now).thenReturn(now);
            provider.subscribe(listener1, DatahubPriceSubscription.of(DatahubTariff.REDUCED_ELECTRICITY_TAX,
                    GlobalLocationNumber.of("5790000432752"), DatahubTariffFilterFactory.getReducedElectricityTax()));
            provider.subscribe(listener1, DatahubPriceSubscription.of(DatahubTariff.SYSTEM_TARIFF,
                    GlobalLocationNumber.of("5790000432752"), DatahubTariffFilterFactory.getSystemTariff()));
            ArgumentCaptor<SchedulerRunnable> jobs = ArgumentCaptor.forClass(SchedulerRunnable.class);
            ArgumentCaptor<Instant> times = ArgumentCaptor.forClass(Instant.class);
            verify(scheduler, times(2)).at(jobs.capture(), times.capture());

            long[] minimumDelays = { 60, 96, 60, 96 };
            long[] maximumDelays = { 72, 144, 72, 144 };
            for (int i = 0; i < minimumDelays.length; i++) {
                jobs.getValue().run();
                verify(scheduler, times(3 + i)).at(jobs.capture(), times.capture());
                Duration delay = Duration.between(now, times.getValue());
                assertThat("Retry scheduled too early", delay,
                        greaterThanOrEqualTo(Duration.ofSeconds(minimumDelays[i])));
                assertThat("Backoff did not reset", delay, lessThanOrEqualTo(Duration.ofSeconds(maximumDelays[i])));
            }
            verify(apiController, times(5)).getDatahubPriceLists(any(GlobalLocationNumber.class), eq(ChargeType.Tariff),
                    any(), anyMap());
        }
    }

    @Test
    void successfulEmptySpotResponsesPreserveMissingDataBackoff() throws Exception {
        Instant now = Instant.parse("2026-12-30T14:00:00Z");
        Clock clock = Clock.fixed(now, DATAHUB_TIMEZONE);
        when(timeZoneProvider.getTimeZone()).thenReturn(DATAHUB_TIMEZONE);
        when(apiController.getDayAheadPrices(any(String.class), any(Currency.class), any(DateQueryParameter.class),
                any(DateQueryParameter.class), anyMap())).thenReturn(new DayAheadPriceRecord[] {});

        try (MockedStatic<Clock> clocks = mockStatic(Clock.class, CALLS_REAL_METHODS);
                MockedStatic<Instant> instants = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
            clocks.when(Clock::systemDefaultZone).thenReturn(clock);
            instants.when(Instant::now).thenReturn(now);
            provider.subscribe(listener1, SpotPriceSubscription.of("DK1", Currency.getInstance("DKK")));
            ArgumentCaptor<SchedulerRunnable> jobs = ArgumentCaptor.forClass(SchedulerRunnable.class);
            ArgumentCaptor<Instant> times = ArgumentCaptor.forClass(Instant.class);
            verify(scheduler).at(jobs.capture(), times.capture());
            jobs.getValue().run();
            verify(scheduler, times(3)).at(jobs.capture(), times.capture());
            Duration firstDelay = Duration.between(now, times.getValue());
            assertThat(firstDelay, greaterThanOrEqualTo(Duration.ofSeconds(600)));
            assertThat(firstDelay, lessThanOrEqualTo(Duration.ofSeconds(720)));

            jobs.getValue().run();
            verify(scheduler, times(5)).at(jobs.capture(), times.capture());
            Duration secondDelay = Duration.between(now, times.getValue());
            assertThat(secondDelay, greaterThanOrEqualTo(Duration.ofSeconds(960)));
            assertThat(secondDelay, lessThanOrEqualTo(Duration.ofSeconds(1440)));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void spotPricesArePublishedAndOnlyCompletePricesNotifiedWhenLaterRequestFails(boolean complete) throws Exception {
        Instant now = Instant.parse("2026-12-30T14:00:00Z");
        Clock clock = Clock.fixed(now, NORD_POOL_TIMEZONE);
        DayAheadPriceRecord[] records = spotPriceRecords(now, complete);
        Map<Instant, BigDecimal> expectedPrices = Stream.of(records)
                .collect(Collectors.toMap(DayAheadPriceRecord::time, record -> BigDecimal.ONE));
        AtomicReference<String> downloadedArea = new AtomicReference<>("");
        when(timeZoneProvider.getTimeZone()).thenReturn(NORD_POOL_TIMEZONE);
        when(apiController.getDayAheadPrices(any(String.class), any(Currency.class), any(DateQueryParameter.class),
                any(DateQueryParameter.class), anyMap())).thenAnswer(invocation -> {
                    downloadedArea.set(invocation.getArgument(0));
                    return records;
                }).thenThrow(new DataServiceRateLimitException("Rate limited", Duration.ofSeconds(60)));

        try (MockedStatic<Clock> clocks = mockStatic(Clock.class, CALLS_REAL_METHODS);
                MockedStatic<Instant> instants = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
            clocks.when(Clock::systemDefaultZone).thenReturn(clock);
            instants.when(Instant::now).thenReturn(now);
            provider.subscribe(listener1, SpotPriceSubscription.of("DK1", CURRENCY_DKK));
            provider.subscribe(listener2, SpotPriceSubscription.of("DK2", CURRENCY_DKK));
            ArgumentCaptor<SchedulerRunnable> jobs = ArgumentCaptor.forClass(SchedulerRunnable.class);
            ArgumentCaptor<Instant> times = ArgumentCaptor.forClass(Instant.class);
            verify(scheduler, times(2)).at(jobs.capture(), times.capture());
            jobs.getValue().run();

            boolean dk1Downloaded = "DK1".equals(downloadedArea.get());
            MockedListener completedListener = dk1Downloaded ? listener1 : listener2;
            MockedListener failedListener = dk1Downloaded ? listener2 : listener1;
            InOrder publication = inOrder(completedListener);
            publication.verify(completedListener).onSpotPrices(expectedPrices, CURRENCY_DKK);
            if (complete) {
                publication.verify(completedListener).onDayAheadAvailable();
            }
            verify(completedListener, times(complete ? 1 : 0)).onDayAheadAvailable();
            verify(failedListener, never()).onDayAheadAvailable();
            verify(completedListener).onCommunicationError(any());

            verify(scheduler, times(3)).at(jobs.capture(), times.capture());
            Duration delay = Duration.between(now, times.getValue());
            assertThat(delay, greaterThanOrEqualTo(Duration.ofSeconds(60)));
            assertThat(delay, lessThanOrEqualTo(Duration.ofSeconds(72)));
            jobs.getValue().run();
            verify(completedListener, times(complete ? 1 : 0)).onDayAheadAvailable();
            verify(failedListener, never()).onDayAheadAvailable();
        }
    }

    @Test
    void interruptedRefreshDoesNotPublishNotifyOrReschedule() throws Exception {
        Instant now = Instant.parse("2026-12-30T14:00:00Z");
        Clock clock = Clock.fixed(now, NORD_POOL_TIMEZONE);
        DayAheadPriceRecord[] records = spotPriceRecords(now, true);
        when(timeZoneProvider.getTimeZone()).thenReturn(NORD_POOL_TIMEZONE);
        when(apiController.getDayAheadPrices(any(String.class), any(Currency.class), any(DateQueryParameter.class),
                any(DateQueryParameter.class), anyMap())).thenReturn(records).thenThrow(new InterruptedException());

        try (MockedStatic<Clock> clocks = mockStatic(Clock.class, CALLS_REAL_METHODS);
                MockedStatic<Instant> instants = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
            clocks.when(Clock::systemDefaultZone).thenReturn(clock);
            instants.when(Instant::now).thenReturn(now);
            provider.subscribe(listener1, SpotPriceSubscription.of("DK1", CURRENCY_DKK));
            provider.subscribe(listener2, SpotPriceSubscription.of("DK2", CURRENCY_DKK));
            ArgumentCaptor<SchedulerRunnable> jobs = ArgumentCaptor.forClass(SchedulerRunnable.class);
            verify(scheduler, times(2)).at(jobs.capture(), any(Instant.class));
            jobs.getValue().run();

            assertThat(Thread.interrupted(), is(true));
            verify(listener1, never()).onDayAheadAvailable();
            verify(listener2, never()).onDayAheadAvailable();
            verify(listener1, never()).onSpotPrices(anyMap(), any());
            verify(listener2, never()).onSpotPrices(anyMap(), any());
            verify(scheduler, times(2)).at(any(SchedulerRunnable.class), any(Instant.class));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void sharedSpotCachesArePublishedBeforeEvents(boolean hourlyFirst) throws Exception {
        Instant now = Instant.parse("2026-12-30T14:00:00Z");
        Clock clock = Clock.fixed(now, NORD_POOL_TIMEZONE);
        DayAheadPriceRecord[] records = spotPriceRecords(now, true);
        Map<Instant, BigDecimal> quarterHourlyPrices = Stream.of(records)
                .collect(Collectors.toMap(DayAheadPriceRecord::time, record -> BigDecimal.ONE));
        Map<Instant, BigDecimal> hourlyPrices = Stream.of(records)
                .filter(record -> record.time().equals(record.time().truncatedTo(ChronoUnit.HOURS)))
                .collect(Collectors.toMap(DayAheadPriceRecord::time, record -> BigDecimal.ONE));
        when(timeZoneProvider.getTimeZone()).thenReturn(NORD_POOL_TIMEZONE);
        when(apiController.getDayAheadPrices(any(String.class), any(Currency.class), any(DateQueryParameter.class),
                any(DateQueryParameter.class), anyMap())).thenReturn(records);
        for (MockedListener listener : List.of(listener1, listener2)) {
            doAnswer(invocation -> {
                verify(listener1).onSpotPrices(hourlyFirst ? hourlyPrices : quarterHourlyPrices, CURRENCY_DKK);
                verify(listener2).onSpotPrices(hourlyFirst ? quarterHourlyPrices : hourlyPrices, CURRENCY_DKK);
                return null;
            }).when(listener).onDayAheadAvailable();
        }

        try (MockedStatic<Clock> clocks = mockStatic(Clock.class, CALLS_REAL_METHODS);
                MockedStatic<Instant> instants = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
            clocks.when(Clock::systemDefaultZone).thenReturn(clock);
            instants.when(Instant::now).thenReturn(now);
            provider.subscribe(listener1, SpotPriceSubscription.of("DK1", CURRENCY_DKK, hourlyFirst));
            provider.subscribe(listener2, SpotPriceSubscription.of("DK1", CURRENCY_DKK, !hourlyFirst));
            ArgumentCaptor<SchedulerRunnable> jobs = ArgumentCaptor.forClass(SchedulerRunnable.class);
            verify(scheduler, times(2)).at(jobs.capture(), any(Instant.class));
            jobs.getValue().run();
            verify(listener1).onDayAheadAvailable();
            verify(listener2).onDayAheadAvailable();

            verify(scheduler, times(4)).at(jobs.capture(), any(Instant.class));
            jobs.getValue().run();
            verify(listener1).onDayAheadAvailable();
            verify(listener2).onDayAheadAvailable();
            verify(apiController).getDayAheadPrices(any(String.class), any(Currency.class),
                    any(DateQueryParameter.class), any(DateQueryParameter.class), anyMap());
        }
    }

    private DayAheadPriceRecord[] spotPriceRecords(Instant now, boolean complete) {
        Instant start = now.truncatedTo(ChronoUnit.HOURS)
                .minus(Duration.ofHours(ElectricityPriceSubscriptionCache.NUMBER_OF_HISTORIC_HOURS));
        Instant end = complete
                ? now.atZone(NORD_POOL_TIMEZONE).toLocalDate().plusDays(2).atStartOfDay(NORD_POOL_TIMEZONE).toInstant()
                : now.plus(Duration.ofHours(1));
        return Stream.iterate(start, time -> time.isBefore(end), time -> time.plusSeconds(900))
                .map(time -> new DayAheadPriceRecord(time, BigDecimal.valueOf(1000), BigDecimal.valueOf(1000)))
                .toArray(DayAheadPriceRecord[]::new);
    }

    private class MockedListener implements ElectricityPriceListener {
        @Override
        public void onDayAheadAvailable() {
        }

        @Override
        public void onCurrentSpotPrice(@Nullable BigDecimal price, Currency currency) {
        }

        @Override
        public void onSpotPrices(Map<Instant, BigDecimal> spotPrices, Currency currency) {
        }

        @Override
        public void onCurrentTariff(DatahubTariff datahubTariff, @Nullable BigDecimal tariff) {
        }

        @Override
        public void onTariffs(DatahubTariff datahubTariff, Map<Instant, BigDecimal> tariffs) {
        }

        @Override
        public void onPropertiesUpdated(Map<String, String> properties) {
        }

        @Override
        public void onCommunicationError(@Nullable String description) {
        }
    }
}
