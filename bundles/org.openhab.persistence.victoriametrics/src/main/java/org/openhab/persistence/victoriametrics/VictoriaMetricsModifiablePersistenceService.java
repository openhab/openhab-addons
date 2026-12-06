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
package org.openhab.persistence.victoriametrics;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.items.Item;
import org.openhab.core.persistence.FilterCriteria;
import org.openhab.core.persistence.HistoricItem;
import org.openhab.core.persistence.ModifiablePersistenceService;
import org.openhab.core.persistence.PersistenceItemInfo;
import org.openhab.core.persistence.strategy.PersistenceStrategy;
import org.openhab.core.types.State;
import org.openhab.persistence.victoriametrics.internal.VictoriaMetricsStateConvertUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The VictoriaMetrics persistence service as {@link ModifiablePersistenceService}, registered instead of
 * {@link VictoriaMetricsPersistenceService} if storing states with a timestamp is enabled.
 * <p>
 * VictoriaMetrics cannot replace a stored sample and can only delete complete series, so this is not a complete
 * modifiable persistence service: a state stored for an existing timestamp is stored as an additional sample (with
 * deduplication, VictoriaMetrics keeps the higher value), states more than {@link #FUTURE_TOLERANCE} in the future are
 * not stored, and nothing is removed.
 *
 * @author Michael Weger - Initial contribution
 */
@NonNullByDefault
final class VictoriaMetricsModifiablePersistenceService implements ModifiablePersistenceService {
    static final Duration FUTURE_TOLERANCE = Duration.ofSeconds(5);

    private final Logger logger = LoggerFactory.getLogger(VictoriaMetricsModifiablePersistenceService.class);
    private final VictoriaMetricsPersistenceService service;

    VictoriaMetricsModifiablePersistenceService(VictoriaMetricsPersistenceService service) {
        this.service = service;
    }

    @Override
    public String getId() {
        return service.getId();
    }

    @Override
    public String getLabel(@Nullable Locale locale) {
        return service.getLabel(locale);
    }

    @Override
    public List<PersistenceStrategy> getDefaultStrategies() {
        return service.getDefaultStrategies();
    }

    @Override
    public Set<PersistenceItemInfo> getItemInfo() {
        return service.getItemInfo();
    }

    @Override
    public void store(Item item) {
        service.store(item);
    }

    @Override
    public void store(Item item, @Nullable String alias) {
        service.store(item, alias);
    }

    @Override
    public void store(Item item, ZonedDateTime date, State state) {
        store(item, date, state, null);
    }

    @Override
    public void store(Item item, ZonedDateTime date, State state, @Nullable String alias) {
        Instant timeStamp = date.toInstant();
        // keeps forecasts out, which would need replacing and removing stored states; the tolerance covers a device
        // clock that is corrected to whole seconds
        if (timeStamp.isAfter(Instant.now().plus(FUTURE_TOLERANCE))) {
            logger.debug("State of item '{}' for {} is not stored, only states up to {} seconds after the current time "
                    + "are stored", item.getName(), date, FUTURE_TOLERANCE.toSeconds());
            return;
        }
        State itemState = VictoriaMetricsStateConvertUtils.toItemStateType(state, item);
        if (itemState == null) {
            logger.warn("State {} of item '{}' for {} is not stored, it cannot be converted to the item unit", state,
                    item.getName(), date);
            return;
        }
        service.store(item, itemState, timeStamp, alias);
    }

    @Override
    public boolean remove(FilterCriteria filter) throws IllegalArgumentException {
        String itemName = filter.getItemName();
        if (itemName == null) {
            throw new IllegalArgumentException("Item name must not be null");
        }
        logger.debug("States of item '{}' are not removed, VictoriaMetrics can only delete complete series", itemName);
        return false;
    }

    @Override
    public Iterable<HistoricItem> query(FilterCriteria filter) {
        return service.query(filter);
    }

    @Override
    public Iterable<HistoricItem> query(FilterCriteria filter, @Nullable String alias) {
        return service.query(filter, alias);
    }
}
