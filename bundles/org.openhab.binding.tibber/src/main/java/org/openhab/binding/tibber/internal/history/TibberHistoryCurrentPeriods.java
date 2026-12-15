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
package org.openhab.binding.tibber.internal.history;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

import javax.measure.Quantity;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.types.State;

import com.google.gson.JsonObject;

/**
 * The {@link TibberHistoryCurrentPeriods} computes the completed base of the current (running) periods from the
 * stored history series.
 * <p>
 * Live values delivered by the Tibber websocket only describe today. To publish the current week, month and year,
 * the values of the completed days are summed per purpose and used as base which the live values are added to.
 * The running year is taken from the completed MONTHLY entries plus the running month from DAILY, so gaps in the
 * DAILY series (for example after a shutdown longer than the partial fetch window) do not shrink the yearly base.
 * <p>
 * This class is a pure helper: it has no OSGi dependencies and does not read the clock on its own - the reference
 * time is passed in.
 * <p>
 * Values are stored as {@code "<number> <unit>"} or as {@code "<number>"} if no unit is known (e.g. cost in an
 * unknown currency). The unit of the last parsed entry is used for the resulting state; entries which cannot be
 * parsed are ignored.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public final class TibberHistoryCurrentPeriods {

    private static final List<String> PURPOSES = List.of(TibberHistorySeries.PURPOSE_CONSUMPTION,
            TibberHistorySeries.PURPOSE_COST, TibberHistorySeries.PURPOSE_PRODUCTION);

    /**
     * Age after which a live value is no longer added to a published history state. A lost websocket connection
     * must not leave a stale accumulator value in the state.
     */
    static final Duration LIVE_VALUE_MAX_AGE = Duration.ofMinutes(5);

    private TibberHistoryCurrentPeriods() {
    }

    /**
     * Immutable result of {@link #compute(TibberHistorySeries, ZoneId, Instant)}: the summed values per window and
     * purpose plus the timestamps of the newest DAILY entry per purpose, which serve as freshness marker.
     */
    @NonNullByDefault
    public static final class Values {
        private final @Nullable Instant newestDailyEntry;
        private final Map<String, Instant> newestEntryByPurpose;
        private final Map<TibberHistory.TimeWindow, Map<String, State>> values;

        Values(@Nullable Instant newestDailyEntry, Map<String, Instant> newestEntryByPurpose,
                Map<TibberHistory.TimeWindow, Map<String, State>> values) {
            this.newestDailyEntry = newestDailyEntry;
            this.newestEntryByPurpose = Map.copyOf(newestEntryByPurpose);
            Map<TibberHistory.TimeWindow, Map<String, State>> copy = new EnumMap<>(TibberHistory.TimeWindow.class);
            values.forEach((window, windowValues) -> copy.put(window, Map.copyOf(windowValues)));
            this.values = Map.copyOf(copy);
        }

        /**
         * @return timestamp of the newest DAILY entry or {@code null} if the series is empty
         */
        public @Nullable Instant newestDailyEntry() {
            return newestDailyEntry;
        }

        /**
         * Checks if the DAILY series contains an entry for yesterday or later for every purpose the series
         * contains at all.
         *
         * @param zone time zone of the binding
         * @param now reference time
         * @return {@code true} if the completed base covers at least all days before today
         */
        public boolean isFresh(ZoneId zone, Instant now) {
            if (newestDailyEntry == null) {
                return false;
            }
            for (Instant newest : newestEntryByPurpose.values()) {
                if (isBeforeYesterday(newest, zone, now)) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Checks if the DAILY series contains an entry for yesterday or later for the given purpose.
         * A purpose is only allowed to be extended by live values if its own base is complete.
         *
         * @param zone time zone of the binding
         * @param now reference time
         * @param purpose one of {@link TibberHistorySeries#PURPOSE_CONSUMPTION},
         *            {@link TibberHistorySeries#PURPOSE_COST} or {@link TibberHistorySeries#PURPOSE_PRODUCTION}
         * @return {@code true} if the base of the given purpose covers at least all days before today
         */
        public boolean isFresh(ZoneId zone, Instant now, String purpose) {
            @Nullable
            Instant newest = newestEntryByPurpose.get(purpose);
            return newest != null && !isBeforeYesterday(newest, zone, now);
        }

        /**
         * @param window time window
         * @param purpose one of {@link TibberHistorySeries#PURPOSE_CONSUMPTION},
         *            {@link TibberHistorySeries#PURPOSE_COST} or {@link TibberHistorySeries#PURPOSE_PRODUCTION}
         * @return summed state of the completed days of the running period or {@code null} if there is no data
         */
        public @Nullable State get(TibberHistory.TimeWindow window, String purpose) {
            Map<String, State> windowValues = values.get(window);
            return windowValues == null ? null : windowValues.get(purpose);
        }

        private static boolean isBeforeYesterday(Instant entry, ZoneId zone, Instant now) {
            return entry.isBefore(now.atZone(zone).truncatedTo(ChronoUnit.DAYS).minusDays(1).toInstant());
        }
    }

    /**
     * Sums the entries of the running week and month from the DAILY series.
     *
     * @param daily DAILY history series
     * @param zone time zone of the binding
     * @param now reference time
     * @return immutable values of the completed days per window and purpose
     */
    public static Values compute(TibberHistorySeries daily, ZoneId zone, Instant now) {
        return compute(daily, new TibberHistorySeries(null), zone, now);
    }

    /**
     * Sums the entries of the running week, month and year up to (but excluding) today.
     * <p>
     * The week and the month are summed from the DAILY series. The year uses the completed MONTHLY entries for
     * finished months (falling back to DAILY for months the MONTHLY store does not cover) and the DAILY entries of
     * the running month.
     *
     * @param daily DAILY history series
     * @param monthly MONTHLY history series
     * @param zone time zone of the binding
     * @param now reference time
     * @return immutable values of the completed days per window and purpose
     */
    public static Values compute(TibberHistorySeries daily, TibberHistorySeries monthly, ZoneId zone, Instant now) {
        ZonedDateTime nowZdt = now.atZone(zone);
        Instant startOfToday = nowZdt.truncatedTo(ChronoUnit.DAYS).toInstant();
        Instant startOfMonth = nowZdt.withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS).toInstant();
        Instant startOfYear = nowZdt.withDayOfYear(1).truncatedTo(ChronoUnit.DAYS).toInstant();

        Map<TibberHistory.TimeWindow, Map<String, State>> values = new EnumMap<>(TibberHistory.TimeWindow.class);
        values.put(TibberHistory.TimeWindow.WEEKLY, sumRange(daily,
                TibberHistoryAggregator.currentPeriodStart(TibberHistory.TimeWindow.WEEKLY, nowZdt), startOfToday));
        values.put(TibberHistory.TimeWindow.MONTHLY, sumRange(daily, startOfMonth, startOfToday));
        values.put(TibberHistory.TimeWindow.ANNUAL,
                sumYear(daily, monthly, startOfYear, startOfMonth, startOfToday, zone));

        return new Values(daily.isEmpty() ? null : daily.lastKey(), newestEntryByPurpose(daily), values);
    }

    /**
     * Returns true if a live value may be added to a published state: it must have been received within
     * {@link #LIVE_VALUE_MAX_AGE} and on the same day, because the Tibber accumulators describe the running day.
     *
     * @param liveValue live value, may be {@code null}
     * @param liveValueAt timestamp the live value was received, may be {@code null}
     * @param zone time zone of the binding
     * @param now reference time
     * @return true if the live value is current and may be added
     */
    public static boolean isLiveValueCurrent(@Nullable State liveValue, @Nullable Instant liveValueAt, ZoneId zone,
            Instant now) {
        if (liveValue == null || liveValueAt == null) {
            return false;
        }
        if (liveValueAt.plus(LIVE_VALUE_MAX_AGE).isBefore(now)) {
            return false;
        }
        return liveValueAt.atZone(zone).toLocalDate().equals(now.atZone(zone).toLocalDate());
    }

    /**
     * Adds the live value of today to a completed entry if that entry belongs to the running period.
     * <p>
     * The live value is only added while it is recent ({@link #LIVE_VALUE_MAX_AGE}) and was received on the same
     * day, see {@link #isLiveValueCurrent(State, Instant, ZoneId, Instant)}.
     *
     * @param window time window the completed entry belongs to
     * @param completed state of the completed entry
     * @param entryTimestamp timestamp of the completed entry
     * @param liveValue live value of today, may be {@code null}
     * @param liveValueAt timestamp the live value was received, may be {@code null}
     * @param zone time zone of the binding
     * @param now reference time
     * @return completed value extended by the live value if the entry belongs to the running period, otherwise
     *         the unchanged completed value
     */
    public static State addLiveIfCurrentPeriod(TibberHistory.TimeWindow window, State completed, Instant entryTimestamp,
            @Nullable State liveValue, @Nullable Instant liveValueAt, ZoneId zone, Instant now) {
        if (!isLiveValueCurrent(liveValue, liveValueAt, zone, now)) {
            return completed;
        }
        Instant periodStart = TibberHistoryAggregator.currentPeriodStart(window, now.atZone(zone));
        if (entryTimestamp.isBefore(periodStart)) {
            return completed;
        }
        State sum = add(completed, liveValue);
        return sum == null ? completed : sum;
    }

    /**
     * Returns the state to publish for a running period: the completed base extended by the live value if that live
     * value is still current, or {@code null} if neither of them is available.
     * <p>
     * This is the single place which decides whether a retained live value is added, so the date and age rule of
     * {@link #isLiveValueCurrent(State, Instant, ZoneId, Instant)} also applies when the running period has no
     * completed base yet.
     *
     * @param completed summed value of the completed days of the running period, may be {@code null}
     * @param liveValue retained live value of today, may be {@code null}
     * @param liveValueAt timestamp the live value was received, may be {@code null}
     * @param zone time zone of the binding
     * @param now reference time
     * @return state of the running period, or {@code null} if there is no data to publish
     */
    public static @Nullable State currentPeriodState(@Nullable State completed, @Nullable State liveValue,
            @Nullable Instant liveValueAt, ZoneId zone, Instant now) {
        if (!isLiveValueCurrent(liveValue, liveValueAt, zone, now)) {
            return completed;
        }
        if (completed == null) {
            return liveValue;
        }
        State sum = add(completed, liveValue);
        return sum == null ? completed : sum;
    }

    /**
     * Adds the live value of today to the completed base of the running period.
     *
     * @param completed summed value of the completed days of the running period
     * @param today live value of today
     * @return sum of both values, or {@code null} if the states are of an unsupported type or cannot be converted
     *         to a common unit
     */
    public static @Nullable State add(@Nullable State completed, @Nullable State today) {
        if (completed instanceof QuantityType<?> completedQuantity && today instanceof QuantityType<?> todayQuantity) {
            return addQuantities(completedQuantity, todayQuantity);
        }
        if (completed instanceof DecimalType completedDecimal && today instanceof DecimalType todayDecimal) {
            BigDecimal sum = completedDecimal.toBigDecimal().add(todayDecimal.toBigDecimal());
            return DecimalType.valueOf(sum.toPlainString());
        }
        return null;
    }

    private static <T extends Quantity<T>> @Nullable State addQuantities(QuantityType<T> completed,
            QuantityType<?> today) {
        QuantityType<?> converted = today.toUnit(completed.getUnit());
        if (converted == null) {
            return null;
        }
        return new QuantityType<>(completed.toBigDecimal().add(converted.toBigDecimal()), completed.getUnit());
    }

    private static Map<String, State> sumRange(TibberHistorySeries series, Instant from, Instant toExclusive) {
        Accumulator accumulator = new Accumulator();
        addRange(accumulator, series, from, toExclusive);
        return accumulator.toStates();
    }

    private static Map<String, State> sumYear(TibberHistorySeries daily, TibberHistorySeries monthly, Instant yearStart,
            Instant monthStart, Instant startOfToday, ZoneId zone) {
        Accumulator accumulator = new Accumulator();
        ZonedDateTime month = yearStart.atZone(zone);
        ZonedDateTime runningMonth = monthStart.atZone(zone);
        while (month.isBefore(runningMonth)) {
            ZonedDateTime nextMonth = month.plusMonths(1);
            addMonthlyOrDaily(accumulator, daily, monthly, month.toInstant(), nextMonth.toInstant());
            month = nextMonth;
        }
        // the running month is not stored yet, so its completed days come from DAILY
        addRange(accumulator, daily, monthStart, startOfToday);
        return accumulator.toStates();
    }

    /**
     * Adds one completed month to the annual sum: the value of the MONTHLY series per purpose, falling back to the
     * DAILY days of the month for every purpose the MONTHLY entries do not carry.
     * <p>
     * Consumption/cost and production are delivered by different queries, so a month can have a production-only
     * monthly entry while the daily store contains both. Using the monthly entry alone would drop that month's
     * consumption and cost from the annual sum.
     */
    private static void addMonthlyOrDaily(Accumulator accumulator, TibberHistorySeries daily,
            TibberHistorySeries monthly, Instant from, Instant toExclusive) {
        // Defensive copies of the live-backed views to avoid a ConcurrentModificationException if another thread
        // merges new data into the series while we iterate.
        SortedMap<Instant, JsonObject> monthlyEntries = new TreeMap<>(monthly.subMap(from, toExclusive));
        Set<String> coveredPurposes = new HashSet<>();
        for (JsonObject entry : monthlyEntries.values()) {
            for (String purpose : PURPOSES) {
                if (entry.has(purpose)) {
                    coveredPurposes.add(purpose);
                }
            }
            accumulator.add(entry);
        }
        if (coveredPurposes.size() == PURPOSES.size()) {
            return;
        }
        for (JsonObject entry : new TreeMap<>(daily.subMap(from, toExclusive)).values()) {
            for (String purpose : PURPOSES) {
                if (!coveredPurposes.contains(purpose) && entry.has(purpose)) {
                    accumulator.add(purpose, entry.get(purpose).getAsString());
                }
            }
        }
    }

    private static void addRange(Accumulator accumulator, TibberHistorySeries series, Instant from,
            Instant toExclusive) {
        for (JsonObject data : new TreeMap<>(series.subMap(from, toExclusive)).values()) {
            accumulator.add(data);
        }
    }

    private static Map<String, Instant> newestEntryByPurpose(TibberHistorySeries daily) {
        Map<String, Instant> newest = new HashMap<>();
        // Defensive copy of the live-backed series so a concurrent merge cannot break the iteration
        for (Map.Entry<Instant, JsonObject> entry : new TreeMap<>(daily).entrySet()) {
            for (String purpose : PURPOSES) {
                if (entry.getValue().has(purpose)) {
                    newest.put(purpose, entry.getKey());
                }
            }
        }
        return newest;
    }

    /** Sums the values of all purposes of the added entries. */
    @NonNullByDefault
    private static final class Accumulator {
        private final Map<String, BigDecimal> sums = new HashMap<>();
        private final Map<String, String> units = new HashMap<>();

        void add(JsonObject data) {
            for (String purpose : PURPOSES) {
                if (data.has(purpose)) {
                    add(purpose, data.get(purpose).getAsString());
                }
            }
        }

        void add(String purpose, String raw) {
            TibberQuantity.@Nullable Parsed parsed = TibberQuantity.parse(raw);
            if (parsed == null) {
                return;
            }
            @Nullable
            BigDecimal sum = sums.get(purpose);
            if (sum == null) {
                sums.put(purpose, parsed.value());
                @Nullable
                String unit = parsed.unit();
                if (unit != null) {
                    units.put(purpose, unit);
                }
                return;
            }
            @Nullable
            String knownUnit = units.get(purpose);
            @Nullable
            String valueUnit = parsed.unit();
            BigDecimal value = parsed.value();
            if (knownUnit != null && valueUnit != null && !knownUnit.equals(valueUnit)) {
                // a value delivered in a different unit must be converted instead of summing its plain number
                @Nullable
                BigDecimal converted = TibberQuantity.convert(value, valueUnit, knownUnit);
                if (converted == null) {
                    return;
                }
                value = converted;
            } else if (knownUnit == null && valueUnit != null) {
                // adopt the unit of the first entry which has one
                units.put(purpose, valueUnit);
            }
            sums.put(purpose, sum.add(value));
        }

        Map<String, State> toStates() {
            Map<String, State> states = new HashMap<>();
            for (Map.Entry<String, BigDecimal> entry : sums.entrySet()) {
                @Nullable
                String unit = units.get(entry.getKey());
                states.put(entry.getKey(), createState(entry.getValue(), unit));
            }
            return states;
        }
    }

    private static State createState(BigDecimal sum, @Nullable String unit) {
        String value = sum.toPlainString();
        return unit == null ? DecimalType.valueOf(value) : QuantityType.valueOf(value + " " + unit);
    }
}
