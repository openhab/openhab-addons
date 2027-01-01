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
package org.openhab.binding.dreame.internal.model;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Covers model and firmware selection for the two Dreame vacuum state schemas.
 *
 * @author Ronny Grun - Initial contribution
 */
@NonNullByDefault
class DreameVacuumCapabilitiesTest {
    @Test
    void recognizesReferencedVacuumModels() {
        assertTrue(DreameVacuumCapabilities.isSupported("dreame.vacuum.r5039a"));
        assertTrue(DreameVacuumCapabilities.isSupported("dreame.vacuum.r2532w"));
        assertTrue(DreameVacuumCapabilities.isSupported("dreame.vacuum.r50485"));
        assertTrue(DreameVacuumCapabilities.isSupported("dreame.vacuum.r5048a"));
        assertTrue(DreameVacuumCapabilities.isSupported("dreame.vacuum.r5048h"));
        assertTrue(DreameVacuumCapabilities.isSupported("dreame.vacuum.r9446b"));
        assertTrue(DreameVacuumCapabilities.isSupported("dreame.vacuum.r9446j"));
        assertTrue(DreameVacuumCapabilities.isSupported("dreame.vacuum.r501h"));
        assertTrue(DreameVacuumCapabilities.isSupported("dreame.vacuum.r5089b"));
        assertTrue(DreameVacuumCapabilities.isSupported("dreame.vacuum.r6001a"));
        assertTrue(DreameVacuumCapabilities.isSupported("dreame.vacuum.r9538a"));
        assertTrue(DreameVacuumCapabilities.isSupported("mova.vacuum.r2582h"));
        assertFalse(DreameVacuumCapabilities.isSupported("dreame.vacuum.unknown"));
    }

    @Test
    void excludesLegacyXiaomiModelsFromTheCommonProtocol() {
        assertFalse(DreameVacuumCapabilities.isSupported("dreame.vacuum.ma1808"));
        assertFalse(DreameVacuumCapabilities.isSupported("dreame.vacuum.mb1808"));
        assertFalse(DreameVacuumCapabilities.isSupported("dreame.vacuum.mc1808"));
        assertFalse(DreameVacuumCapabilities.isSupported("dreame.vacuum.md1808"));
    }

    @Test
    void selectsOldAndNewStateSchemasByModel() {
        assertFalse(DreameVacuumCapabilities.usesNewStateSchema(device("dreame.vacuum.r2228o", "4.3.9_1609")));
        assertTrue(DreameVacuumCapabilities.usesNewStateSchema(device("dreame.vacuum.r9445d", "4.3.9_1609")));
        assertTrue(DreameVacuumCapabilities.usesNewStateSchema(device("dreame.vacuum.unknown", "")));
    }

    @Test
    void appliesFirmwareThresholdForTransitionalModels() {
        assertFalse(DreameVacuumCapabilities.usesNewStateSchema(device("dreame.vacuum.r2316", "4.3.3_1018")));
        assertTrue(DreameVacuumCapabilities.usesNewStateSchema(device("dreame.vacuum.r2316", "4.3.3_1019")));
        assertFalse(DreameVacuumCapabilities.usesNewStateSchema(device("dreame.vacuum.r2316", "unknown")));
    }

    @Test
    void selectsCleaningModeEncodingFromModelCapabilitiesAndBase() {
        DreameDevice nonLifting = device("dreame.vacuum.p2008", "");
        DreameDevice lifting = device("dreame.vacuum.r9445d", "");

        assertFalse(DreameVacuumCapabilities.usesReversedCleaningMode(nonLifting, false));
        assertTrue(DreameVacuumCapabilities.usesReversedCleaningMode(nonLifting, true));
        assertTrue(DreameVacuumCapabilities.usesReversedCleaningMode(lifting, false));
    }

    @Test
    void selectsReferenceCapabilitiesForMovaModels() {
        DreameDevice olderMova = device("mova.vacuum.r2567a", "4.3.9_3938");
        DreameDevice movaV50 = device("mova.vacuum.r2582h", "4.3.9_4676");

        assertFalse(DreameVacuumCapabilities.usesNewStateSchema(olderMova));
        assertFalse(DreameVacuumCapabilities.usesReversedCleaningMode(olderMova, false));
        assertTrue(DreameVacuumCapabilities.usesNewStateSchema(movaV50));
        assertTrue(DreameVacuumCapabilities.usesReversedCleaningMode(movaV50, false));
        assertFalse(DreameVacuumCapabilities.supportsMoppingAfterSweeping(olderMova));
        assertTrue(DreameVacuumCapabilities.supportsMoppingAfterSweeping(movaV50));
    }

    private static DreameDevice device(String model, String version) {
        return new DreameDevice("test", "test", model, version, "", "", "");
    }
}
