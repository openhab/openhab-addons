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
package org.openhab.binding.fronius.internal.action;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import javax.measure.quantity.Power;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.fronius.internal.api.FroniusBatteryControl;
import org.openhab.binding.fronius.internal.api.FroniusConfigApiClient;
import org.openhab.binding.fronius.internal.handler.FroniusBatteryHandler;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.firmware.types.SemverVersion;

/**
 * Tests for {@link FroniusBatteryActions}.
 *
 * @author Christian Jonak-Möchel - Initial contribution
 */
@NonNullByDefault
class FroniusBatteryActionsTest {

    @Test
    void actionsReturnFalseForAnInvalidPower() {
        FroniusConfigApiClient configApiClient = mock(FroniusConfigApiClient.class);
        FroniusBatteryHandler handler = mock(FroniusBatteryHandler.class);
        when(handler.getBatteryControl()).thenReturn(new FroniusBatteryControl(configApiClient,
                SemverVersion.fromString("1.41.10"), "http", "fronius", "customer", "secret"));
        FroniusBatteryActions actions = new FroniusBatteryActions();
        actions.setThingHandler(handler);
        QuantityType<Power> invalid = new QuantityType<>(-0.5, Units.WATT);

        assertFalse(actions.forceBatteryCharging(invalid));
        assertFalse(actions.limitBatteryCharging(invalid));
        assertFalse(actions.limitBatteryDischarging(invalid));
        assertFalse(actions.forceBatteryDischarging(invalid));
        verifyNoInteractions(configApiClient);
    }
}
