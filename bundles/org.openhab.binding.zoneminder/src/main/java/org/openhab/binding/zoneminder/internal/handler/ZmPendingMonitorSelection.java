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
package org.openhab.binding.zoneminder.internal.handler;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.zoneminder.internal.handler.ZmMonitorCache.State;

/**
 * Latest monitor-ID selection kept while cached authorization is unusable.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
final class ZmPendingMonitorSelection {

    record Request(String monitorIdChannelId, String urlChannelId, String type, String id) {
    }

    record Resolution(Request request, boolean usable) {
    }

    private final Map<String, Request> byUrlChannel = new ConcurrentHashMap<>();

    void remember(Request request) {
        byUrlChannel.put(request.urlChannelId(), request);
    }

    void forget(String urlChannelId) {
        byUrlChannel.remove(urlChannelId);
    }

    void clear() {
        byUrlChannel.clear();
    }

    Collection<Request> snapshot() {
        return List.copyOf(byUrlChannel.values());
    }

    static List<Resolution> resolve(State state, Collection<Request> pending) {
        List<Resolution> resolutions = new ArrayList<>(pending.size());
        for (Request request : pending) {
            resolutions.add(new Resolution(request, ZmMonitorCache.isUsableMonitorId(state, request.id())));
        }
        return resolutions;
    }
}
