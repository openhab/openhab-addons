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
package org.openhab.binding.nuki.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.nuki.internal.dto.BridgeApiCallbackListCallbackDto;

/**
 * Tests for callback management of {@link NukiBridgeHandler}.
 *
 * @author Jan Vybíral - Initial contribution
 */
@NonNullByDefault
class NukiBridgeHandlerTest {

    private static final String CALLBACK = "http://192.168.0.10:8080/nuki/bcb?callbackId=instance-1";

    private static BridgeApiCallbackListCallbackDto callback(int id, String url) {
        BridgeApiCallbackListCallbackDto dto = new BridgeApiCallbackListCallbackDto();
        dto.setId(id);
        dto.setUrl(url);
        return dto;
    }

    @Test
    void callbackOfThisInstanceOnDifferentHostIsStale() {
        List<BridgeApiCallbackListCallbackDto> callbacks = List
                .of(callback(0, "http://192.168.0.99:8080/nuki/bcb?callbackId=instance-1"));

        assertEquals(List.of(0), NukiBridgeHandler.findStaleCallbackIds(callbacks, CALLBACK));
    }

    @Test
    void callbackOfThisInstanceOnDifferentPortIsStale() {
        List<BridgeApiCallbackListCallbackDto> callbacks = List
                .of(callback(2, "http://192.168.0.10:9090/nuki/bcb?callbackId=instance-1"));

        assertEquals(List.of(2), NukiBridgeHandler.findStaleCallbackIds(callbacks, CALLBACK));
    }

    @Test
    void callbackWithoutQueryRegisteredByPreviousVersionIsStale() {
        List<BridgeApiCallbackListCallbackDto> callbacks = List.of(callback(1, "http://192.168.0.10:8080/nuki/bcb"));

        assertEquals(List.of(1), NukiBridgeHandler.findStaleCallbackIds(callbacks, CALLBACK));
    }

    @Test
    void callbackOfOtherInstanceIsNotStale() {
        List<BridgeApiCallbackListCallbackDto> callbacks = List
                .of(callback(0, "http://192.168.0.20:8080/nuki/bcb?callbackId=instance-2"));

        assertEquals(List.of(), NukiBridgeHandler.findStaleCallbackIds(callbacks, CALLBACK));
    }

    @Test
    void unrelatedCallbackIsNotStale() {
        List<BridgeApiCallbackListCallbackDto> callbacks = List
                .of(callback(0, "http://192.168.0.30:8123/api/webhook/nuki"));

        assertEquals(List.of(), NukiBridgeHandler.findStaleCallbackIds(callbacks, CALLBACK));
    }

    @Test
    void registeredCallbackItselfIsNotStale() {
        List<BridgeApiCallbackListCallbackDto> callbacks = List.of(callback(0, CALLBACK));

        assertEquals(List.of(), NukiBridgeHandler.findStaleCallbackIds(callbacks, CALLBACK));
    }

    @Test
    void onlyStaleCallbacksAreSelected() {
        List<BridgeApiCallbackListCallbackDto> callbacks = List.of(
                callback(0, "http://192.168.0.99:8080/nuki/bcb?callbackId=instance-1"),
                callback(1, "http://192.168.0.30:8123/api/webhook/nuki"),
                callback(2, "http://192.168.0.10:8080/nuki/bcb"));

        assertEquals(List.of(0, 2), NukiBridgeHandler.findStaleCallbackIds(callbacks, CALLBACK));
    }
}
