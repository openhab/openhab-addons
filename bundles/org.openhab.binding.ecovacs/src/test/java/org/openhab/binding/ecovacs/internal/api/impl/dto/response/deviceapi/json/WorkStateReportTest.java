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
package org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.ecovacs.internal.api.model.CleanMode;

import com.google.gson.Gson;

/**
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
class WorkStateReportTest {
    private final Gson gson = new Gson();

    private CleanMode modeOf(String json) {
        return gson.fromJson(json, WorkStateReport.class).determineCleanMode(gson);
    }

    @Test
    void usesStationStateWhileRobotIsIdle() {
        assertEquals(CleanMode.WASHING, modeOf("""
                {"paused":0,"robotState":{"state":"idle"},"stationState":{"state":"washing"}}"""));
    }

    @Test
    void treatsUnknownStationStateAsIdle() {
        // as reported by a Deebot X12S while the station heats the dirty water tank after cleaning
        assertEquals(CleanMode.IDLE, modeOf("""
                {"paused":0,"robotState":{"state":"idle","trigger":"schedule"},
                "stationState":{"state":"dirtyTankHeating","trigger":"app"}}"""));
    }

    @Test
    void usesCleanTypeWhileCleaning() {
        assertEquals(CleanMode.SPOT_AREA, modeOf("""
                {"paused":0,"robotState":{"state":"cleaning","cleanState":{"cid":"1","type":"freeClean"}},
                "stationState":{"state":"idle"}}"""));
    }
}
