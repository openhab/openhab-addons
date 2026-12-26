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
package org.openhab.binding.mercedesme.internal.actions;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.mercedesme.internal.handler.VehicleHandler;
import org.openhab.core.library.types.QuantityType;

/**
 * {@link VehicleActionsTest} checks the rule actions are handed over to the vehicle handler
 *
 * @author Bernd Weymann - Initial contribution
 * @author Simon Spielmann - Tests for the setSeats and setTemperatures actions
 */
@NonNullByDefault
public class VehicleActionsTest {

    @Test
    void forceUpdateIsHandedOverToVehicleHandler() {
        VehicleActions actions = new VehicleActions();
        VehicleHandler handler = mock(VehicleHandler.class);
        actions.setThingHandler(handler);

        actions.forceUpdate();

        verify(handler).forceUpdate();
    }

    @Test
    void forceUpdateWithoutThingHandlerIsIgnored() {
        VehicleActions actions = new VehicleActions();

        // no exception means the missing handler is ignored instead of breaking the rule
        actions.forceUpdate();
    }

    @Test
    void setSeatsIsHandedOverToVehicleHandler() {
        VehicleActions actions = new VehicleActions();
        VehicleHandler handler = mock(VehicleHandler.class);
        when(handler.setSeats(true, null, false, false)).thenReturn(true);
        actions.setThingHandler(handler);

        assertTrue(actions.setSeats(true, null, false, false));
        assertTrue(VehicleActions.setSeats(actions, true, null, false, false));

        verify(handler, times(2)).setSeats(true, null, false, false);
    }

    @Test
    void setTemperaturesIsHandedOverToVehicleHandler() {
        VehicleActions actions = new VehicleActions();
        VehicleHandler handler = mock(VehicleHandler.class);
        QuantityType<?> fahrenheit = QuantityType.valueOf("72 °F");
        when(handler.setTemperatures(fahrenheit, null, 19.5, null)).thenReturn(true);
        actions.setThingHandler(handler);

        assertTrue(actions.setTemperatures(fahrenheit, null, 19.5, null));
        assertTrue(VehicleActions.setTemperatures(actions, fahrenheit, null, 19.5, null));

        verify(handler, times(2)).setTemperatures(fahrenheit, null, 19.5, null);
    }

    @Test
    void actionsWithoutThingHandlerReturnFalse() {
        VehicleActions actions = new VehicleActions();

        assertFalse(actions.setSeats(true, true, true, true));
        assertFalse(actions.setTemperatures(22, 22, 22, 22));
    }
}
