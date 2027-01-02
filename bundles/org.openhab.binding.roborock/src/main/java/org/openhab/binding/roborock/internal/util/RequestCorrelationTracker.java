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
package org.openhab.binding.roborock.internal.util;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Correlates responses with the method and map key of the outgoing request.
 *
 * @author reyhard - Initial contribution
 * @author Leo Siepel - Track the key alongside each map request
 */
@NonNullByDefault
public class RequestCorrelationTracker {
    private final Logger logger = LoggerFactory.getLogger(RequestCorrelationTracker.class);
    private final Map<Integer, Request> requests = new ConcurrentHashMap<>();
    private final Map<Integer, Long> reservationTimestampsById = new ConcurrentHashMap<>();

    private record Request(String methodName, long registeredAt, byte @Nullable [] mapKey) {
    }

    /**
     * Atomically reserves a request id, so that concurrent requests never share one.
     * Reservations are not released explicitly, they expire.
     *
     * @param candidates supplies candidate ids until an unreserved one is found
     * @param timeoutMs time in milliseconds after which a reserved id may be used again
     * @return the reserved request id
     */
    public int reserveRequestId(IntSupplier candidates, long timeoutMs) {
        long now = System.currentTimeMillis();
        reservationTimestampsById.values().removeIf(timestamp -> now - timestamp.longValue() >= timeoutMs);
        int requestId;
        do {
            requestId = candidates.getAsInt();
        } while (requests.containsKey(requestId) || reservationTimestampsById.putIfAbsent(requestId, now) != null);
        return requestId;
    }

    public boolean register(String methodName, int requestId) {
        return requestId > 0
                && requests.putIfAbsent(requestId, new Request(methodName, System.currentTimeMillis(), null)) == null;
    }

    public @Nullable String findMethodByRequestId(int requestId) {
        Request request = requests.get(requestId);
        return request == null ? null : request.methodName();
    }

    public boolean isRequestIdInUse(int requestId) {
        return requests.containsKey(requestId);
    }

    public boolean setMapKey(int requestId, byte[] mapKey) {
        Request request = requests.get(requestId);
        return request != null && isMapRelatedMethod(request.methodName()) && requests.replace(requestId, request,
                new Request(request.methodName(), request.registeredAt(), mapKey));
    }

    public byte @Nullable [] findMapKey(int requestId) {
        Request request = requests.get(requestId);
        return request == null ? null : request.mapKey();
    }

    public void removeByMethod(String methodName) {
        requests.values().removeIf(request -> methodName.equals(request.methodName()));
    }

    public void removeAllExceptMethod(String methodName) {
        requests.values().removeIf(request -> !methodName.equals(request.methodName()));
    }

    public void removeByRequestId(int requestId) {
        requests.remove(requestId);
    }

    /**
     * Removes expired entries, logging map-related expiries at DEBUG level with age information.
     *
     * @param timeoutMs timeout in milliseconds; if <= 0, all entries are removed
     */
    public void cleanupExpired(long timeoutMs) {
        if (timeoutMs <= 0) {
            requests.clear();
            return;
        }

        long now = System.currentTimeMillis();
        requests.forEach((requestId, request) -> {
            long ageMs = now - request.registeredAt();
            if (ageMs >= timeoutMs && requests.remove(requestId, request) && isMapRelatedMethod(request.methodName())) {
                logger.debug("Map correlation expired for request id {}, method '{}', age {}ms", requestId,
                        request.methodName(), ageMs);
            }
        });
    }

    /**
     * Returns true if the method name is related to map requests, for diagnostic logging purposes.
     *
     * @param methodName the method name to check (may be null)
     * @return true if map-related
     */
    public static boolean isMapRelatedMethod(@Nullable String methodName) {
        if (methodName == null) {
            return false;
        }
        return "getMap".equals(methodName) || "get_map_v1".equals(methodName) || "mapDownload".equals(methodName)
                || "downloadRrMap".equals(methodName);
    }
}
