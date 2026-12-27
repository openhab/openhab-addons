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
package org.openhab.binding.mielecloud.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.mielecloud.internal.MieleCloudBindingConstants.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.mielecloud.internal.auth.OAuthTokenRefresher;
import org.openhab.binding.mielecloud.internal.webservice.MieleWebservice;
import org.openhab.binding.mielecloud.internal.webservice.language.CombiningLanguageProvider;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;

/**
 * Tests how the bridge looks up the per-device opt-in for fetching actions.
 *
 * @author Lukas Brinias - Initial contribution
 */
@NonNullByDefault
public class MieleBridgeHandlerFetchActionsTest {
    private static final String DEVICE_IDENTIFIER = "000124430016";
    private static final String OTHER_DEVICE_IDENTIFIER = "000124430017";

    private Thing hood(String deviceIdentifier, Object fetchActions) {
        Map<String, Object> properties = new HashMap<>();
        properties.put(CONFIG_PARAM_DEVICE_IDENTIFIER, deviceIdentifier);
        properties.put(CONFIG_PARAM_FETCH_ACTIONS, fetchActions);
        return withHandler(properties);
    }

    private Thing hoodWithoutTheParameter(String deviceIdentifier) {
        return withHandler(new HashMap<>(Map.of(CONFIG_PARAM_DEVICE_IDENTIFIER, deviceIdentifier)));
    }

    private Thing withHandler(Map<String, Object> properties) {
        Thing thing = mock(Thing.class);
        when(thing.getConfiguration()).thenReturn(new Configuration(properties));
        var handler = new HoodDeviceThingHandler(thing);
        when(thing.getHandler()).thenReturn(handler);
        return thing;
    }

    private MieleBridgeHandler bridgeWith(Thing... things) {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getThings()).thenReturn(List.of(things));
        return new MieleBridgeHandler(bridge, scheduler -> mock(MieleWebservice.class), mock(OAuthTokenRefresher.class),
                mock(CombiningLanguageProvider.class));
    }

    @Test
    public void aDeviceThatSetTheParameterToTrueIsFetching() {
        // given:
        var bridge = bridgeWith(hood(DEVICE_IDENTIFIER, true));

        // when/then:
        assertTrue(bridge.isFetchingActions(DEVICE_IDENTIFIER));
    }

    @Test
    public void aDeviceThatLeftTheParameterOutIsNotFetching() {
        // given:
        var bridge = bridgeWith(hoodWithoutTheParameter(DEVICE_IDENTIFIER));

        // when/then:
        assertFalse(bridge.isFetchingActions(DEVICE_IDENTIFIER));
    }

    @Test
    public void aDeviceThatSetTheParameterToFalseIsNotFetching() {
        // given:
        var bridge = bridgeWith(hood(DEVICE_IDENTIFIER, false));

        // when/then:
        assertFalse(bridge.isFetchingActions(DEVICE_IDENTIFIER));
    }

    @Test
    public void theParameterIsAlsoUnderstoodAsText() {
        // given:
        var bridge = bridgeWith(hood(DEVICE_IDENTIFIER, "true"), hood(OTHER_DEVICE_IDENTIFIER, "false"));

        // when/then:
        assertTrue(bridge.isFetchingActions(DEVICE_IDENTIFIER));
        assertFalse(bridge.isFetchingActions(OTHER_DEVICE_IDENTIFIER));
    }

    @Test
    public void theOptInOfOneDeviceDoesNotApplyToTheOthers() {
        // given:
        var bridge = bridgeWith(hood(DEVICE_IDENTIFIER, true), hoodWithoutTheParameter(OTHER_DEVICE_IDENTIFIER));

        // when/then:
        assertTrue(bridge.isFetchingActions(DEVICE_IDENTIFIER));
        assertFalse(bridge.isFetchingActions(OTHER_DEVICE_IDENTIFIER));
        assertFalse(bridge.isFetchingActions("000000000000"));
    }
}
