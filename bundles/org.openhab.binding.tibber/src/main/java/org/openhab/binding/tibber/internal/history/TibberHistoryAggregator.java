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
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.SortedMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;

/**
 * The {@link TibberHistoryAggregator} fills the gap in coarser time-window series
 * caused by the Tibber API only returning <em>completed</em> periods.
 * <p>
 * For example, an ANNUAL query executed in May 2026 returns data only up to end-2025.
 * This class uses already-fetched finer-resolution data (e.g. MONTHLY) to compute
 * a synthetic "year-to-date" entry for the coarser window (ANNUAL) and injects it
 * into a copy of the coarser series.
 * <p>
 * Aggregation rules:
 * <ul>
 * <li>MONTHLY → ANNUAL: sum all monthly entries whose timestamp falls in the current year</li>
 * <li>DAILY → MONTHLY: sum all daily entries whose timestamp falls in the current month</li>
 * <li>DAILY → WEEKLY: sum all daily entries whose timestamp falls in the current ISO week</li>
 * </ul>
 * WEEKLY data is not used for the current month because weekly entries are dated at the start of a
 * completed ISO week and therefore do not cover a running month.
 * Values without a unit (cost in an unknown currency) are summed as plain numbers, the same way
 * {@link TibberHistoryCurrentPeriods} handles them.
 * Synthetic entries are <strong>not</strong> written back to the persistent store —
 * they are transient and will be superseded by real API data once the period closes.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public class TibberHistoryAggregator {

    private final Logger logger = LoggerFactory.getLogger(TibberHistoryAggregator.class);
    private final ZoneId zoneId;

    /**
     * @param zoneId timezone used to determine period boundaries (year/month/week start)
     */
    public TibberHistoryAggregator(ZoneId zoneId) {
        this.zoneId = zoneId;
    }

    /**
     * Computes a synthetic entry for the current (incomplete) period of the coarser window
     * by summing consumption, cost and production values from the finer-resolution series.
     * The result is injected into a copy of the coarser series — the original is not mutated.
     *
     * @param finer the finer resolution (data source)
     * @param coarser the coarser resolution (target — the one with the gap)
     * @param finerSeries fetched series for the finer window
     * @param coarserSeries fetched series for the coarser window
     * @return enriched coarser series with a synthetic entry for the current period,
     *         or the original coarser series unchanged if no finer data is available
     */
    public TibberHistorySeries fillCurrentPeriod(TibberHistory.TimeWindow finer, TibberHistory.TimeWindow coarser,
            TibberHistorySeries finerSeries, TibberHistorySeries coarserSeries) {
        if (finerSeries.isEmpty()) {
            logger.debug("fillCurrentPeriod: no {} data available — skipping aggregation for {}", finer, coarser);
            return coarserSeries;
        }

        Instant now = Instant.now();
        ZonedDateTime nowZdt = now.atZone(zoneId);

        // Determine the start of the current (incomplete) coarser period
        Instant periodStart = currentPeriodStart(coarser, nowZdt);

        // Collect all finer entries that belong to the current coarser period
        SortedMap<Instant, JsonObject> candidates = finerSeries.tailMap(periodStart);
        if (candidates.isEmpty()) {
            logger.debug("fillCurrentPeriod: no {} entries found after {} — gap stays unfilled", finer, periodStart);
            return coarserSeries;
        }

        // Aggregate: sum consumption, cost, production
        PurposeSum consumption = new PurposeSum();
        PurposeSum cost = new PurposeSum();
        PurposeSum production = new PurposeSum();

        for (Map.Entry<Instant, JsonObject> entry : candidates.entrySet()) {
            // Only include entries that are strictly before now (exclude the current, possibly
            // incomplete sub-period — e.g. today's partial day when aggregating DAILY→WEEKLY)
            if (!entry.getKey().isBefore(now.truncatedTo(ChronoUnit.HOURS))) {
                continue;
            }
            JsonObject data = entry.getValue();
            if (data.has(TibberHistorySeries.PURPOSE_CONSUMPTION)) {
                consumption.add(data.get(TibberHistorySeries.PURPOSE_CONSUMPTION).getAsString());
            }
            if (data.has(TibberHistorySeries.PURPOSE_COST)) {
                cost.add(data.get(TibberHistorySeries.PURPOSE_COST).getAsString());
            }
            if (data.has(TibberHistorySeries.PURPOSE_PRODUCTION)) {
                production.add(data.get(TibberHistorySeries.PURPOSE_PRODUCTION).getAsString());
            }
        }

        // Build synthetic JsonObject (same format as TibberHistorySeries stores)
        JsonObject synthetic = new JsonObject();
        if (consumption.seen) {
            synthetic.addProperty(TibberHistorySeries.PURPOSE_CONSUMPTION, consumption.formatted());
        }
        if (cost.seen) {
            synthetic.addProperty(TibberHistorySeries.PURPOSE_COST, cost.formatted());
        }
        if (production.seen) {
            synthetic.addProperty(TibberHistorySeries.PURPOSE_PRODUCTION, production.formatted());
        }

        if (synthetic.size() == 0) {
            logger.debug("fillCurrentPeriod: aggregation yielded no data for {} → {}", finer, coarser);
            return coarserSeries;
        }

        // Create enriched copy (do not mutate the stored series)
        TibberHistorySeries enriched = new TibberHistorySeries(coarserSeries.toString());
        enriched.put(periodStart, synthetic);
        logger.debug("fillCurrentPeriod: injected synthetic {} entry at {} (consumption={} cost={} production={})",
                coarser, periodStart, consumption.seen ? consumption.formatted() : "n/a",
                cost.seen ? cost.formatted() : "n/a", production.seen ? production.formatted() : "n/a");
        return enriched;
    }

    /**
     * Sums the values of one purpose across the aggregated entries.
     * <p>
     * The unit which is seen first is used for the total. A value which is delivered in a different unit (for
     * example Wh instead of kWh) is converted, so a series with mixed units is still summed correctly. Values
     * without a unit are summed as plain numbers, the same way {@link TibberHistoryCurrentPeriods} handles them.
     */
    @NonNullByDefault
    private final class PurposeSum {
        private BigDecimal total = BigDecimal.ZERO;
        private @Nullable String unit;
        private boolean seen;

        void add(String raw) {
            TibberQuantity.@Nullable Parsed parsed = TibberQuantity.parse(raw);
            if (parsed == null) {
                logger.warn("Cannot parse numeric part of quantity '{}'", raw);
                return;
            }
            @Nullable
            String valueUnit = parsed.unit();
            @Nullable
            String knownUnit = this.unit;
            if (valueUnit != null && knownUnit != null && !knownUnit.equals(valueUnit)) {
                @Nullable
                BigDecimal converted = TibberQuantity.convert(parsed.value(), valueUnit, knownUnit);
                if (converted == null) {
                    logger.debug("Cannot convert quantity '{}' to {} — value skipped", raw, knownUnit);
                    return;
                }
                total = total.add(converted);
            } else {
                total = total.add(parsed.value());
                if (knownUnit == null) {
                    this.unit = valueUnit;
                }
            }
            seen = true;
        }

        String formatted() {
            return format(total, unit);
        }
    }

    /**
     * Returns the start {@link Instant} of the current incomplete period for the given coarser window.
     * <ul>
     * <li>ANNUAL → first instant of the current year</li>
     * <li>MONTHLY → first instant of the current month</li>
     * <li>WEEKLY → first instant of the current ISO week (Monday 00:00)</li>
     * <li>DAILY → first instant of the current day (00:00)</li>
     * </ul>
     */
    static Instant currentPeriodStart(TibberHistory.TimeWindow coarser, ZonedDateTime now) {
        return switch (coarser) {
            case ANNUAL -> now.withDayOfYear(1).truncatedTo(ChronoUnit.DAYS).toInstant();
            case MONTHLY -> now.withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS).toInstant();
            case WEEKLY -> {
                int dayOfWeek = now.getDayOfWeek().getValue(); // 1=Mon … 7=Sun
                yield now.minusDays(dayOfWeek - 1).truncatedTo(ChronoUnit.DAYS).toInstant();
            }
            case DAILY -> now.truncatedTo(ChronoUnit.DAYS).toInstant();
        };
    }

    private static String format(BigDecimal value, @Nullable String unit) {
        String number = value.setScale(4, RoundingMode.HALF_UP).toPlainString();
        return unit == null ? number : number + " " + unit;
    }
}
