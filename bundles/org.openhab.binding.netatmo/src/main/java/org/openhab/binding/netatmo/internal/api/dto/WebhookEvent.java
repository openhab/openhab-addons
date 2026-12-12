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
package org.openhab.binding.netatmo.internal.api.dto;

import java.time.ZonedDateTime;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.netatmo.internal.api.data.EventType;
import org.openhab.binding.netatmo.internal.api.data.NetatmoConstants.TopologyChange;
import org.openhab.binding.netatmo.internal.deserialization.NAObjectMap;
import org.openhab.binding.netatmo.internal.deserialization.NAPushType;

/**
 * The {@link WebhookEvent} is responsible to hold
 * data given back by the Netatmo API when calling the webhook
 *
 * @author Gaël L'hopital - Initial contribution
 *
 */
@NonNullByDefault
public class WebhookEvent extends Event {
    private NAPushType pushType = NAPushType.UNKNOWN;
    private String homeId = "";
    private String roomId = "";
    private String deviceId = "";
    private @Nullable ExtraParams extraParams;
    private @Nullable String snapshotUrl;
    private @Nullable String vignetteUrl;
    private TopologyChange change = TopologyChange.UNKNOWN;
    private NAObjectMap<Person> persons = new NAObjectMap<>();
    // Webhook does not provide the event generation time, so we'll use the event reception time
    private ZonedDateTime time = ZonedDateTime.now();

    public String getHomeId() {
        return homeId;
    }

    public NAObjectMap<Person> getPersons() {
        return persons;
    }

    @Override
    public EventType getEventType() {
        if (extraParams instanceof ExtraParams params) {
            EventType event = params.eventType;
            if (!EventType.UNKNOWN.equals(event)) {
                return event;
            }
        }
        return pushType.event();
    }

    @Override
    public ZonedDateTime getTime() {
        return time;
    }

    @Override
    public @Nullable String getPersonId() {
        return persons.isEmpty() ? null : persons.keySet().iterator().next();
    }

    @Override
    public @Nullable String getSnapshotUrl() {
        return snapshotUrl;
    }

    public @Nullable String getVignetteUrl() {
        return vignetteUrl;
    }

    public Set<String> getNAObjects() {
        Set<String> result = new LinkedHashSet<>();
        result.add(homeId);
        result.add(deviceId);
        result.add(roomId);
        result.add(getCameraId());
        result.addAll(getPersons().keySet());
        if (extraParams instanceof ExtraParams params) {
            result.addAll(params.getNAObjects());
        }
        return result.stream().filter(Predicate.not(String::isBlank))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public @Nullable Dashboard getDashboard(String id) {
        return extraParams instanceof ExtraParams params ? params.getDashboard(id) : null;
    }

    public TopologyChange getChange() {
        return change;
    }
}
