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
package org.openhab.binding.fronius.internal.handler;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.fronius.internal.FroniusBindingConstants;
import org.openhab.binding.fronius.internal.FroniusDynamicStateDescriptionProvider;
import org.openhab.binding.fronius.internal.api.FroniusBatteryControl;
import org.openhab.binding.fronius.internal.api.FroniusCommunicationException;
import org.openhab.binding.fronius.internal.api.FroniusConfigApiClient;
import org.openhab.binding.fronius.internal.api.FroniusConfigApiEndpoint;
import org.openhab.binding.fronius.internal.api.FroniusHttpUtil;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.events.Event;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.i18n.ChannelTypeI18nLocalizationService;
import org.openhab.core.thing.link.ItemChannelLinkRegistry;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateDescriptionFragmentBuilder;

/**
 * Tests the state description of the backup reserved capacity channel of {@link FroniusBatteryHandler}.
 *
 * @author Abd Alrahman Qaroot - Initial contribution
 */
@NonNullByDefault
public class FroniusBatteryHandlerStateDescriptionTest {
    private static final ThingUID BRIDGE_UID = new ThingUID(FroniusBindingConstants.THING_TYPE_BRIDGE, "bridge");
    private static final ThingUID THING_UID = new ThingUID(FroniusBindingConstants.THING_TYPE_BATTERY, "battery");

    private final EventPublisher eventPublisher = mock(EventPublisher.class);
    private final FroniusDynamicStateDescriptionProvider provider = new FroniusDynamicStateDescriptionProvider(
            eventPublisher, mock(ItemChannelLinkRegistry.class), mock(ChannelTypeI18nLocalizationService.class));
    private final FroniusConfigApiClient client = mock(FroniusConfigApiClient.class);
    private final Channel channel = ChannelBuilder
            .create(new ChannelUID(THING_UID, FroniusBindingConstants.BATTERY_BACKUP_RESERVED_CHANNEL)).build();
    private final StateDescription original = Objects.requireNonNull(StateDescriptionFragmentBuilder.create()
            .withMinimum(BigDecimal.valueOf(5)).withMaximum(BigDecimal.valueOf(100)).withStep(BigDecimal.ONE)
            .withPattern("%d %%").withReadOnly(false).build().toStateDescription());

    private String password = "password";

    private FroniusBatteryHandler initializeHandler(Channel... channels) throws Exception {
        FroniusHttpUtil httpUtil = mock(FroniusHttpUtil.class);
        when(httpUtil.executeUrl(any(), anyString(), anyInt()))
                .thenReturn("{\"swrevisions\":{\"GEN24\":\"1.43.7-1\"}}");
        Bridge bridge = BridgeBuilder.create(FroniusBindingConstants.THING_TYPE_BRIDGE, BRIDGE_UID)
                .withConfiguration(
                        new Configuration(Map.of("hostname", "inverter", "username", "user", "password", password)))
                .build();
        FroniusBridgeHandler bridgeHandler = spy(new FroniusBridgeHandler(bridge, mock(HttpClient.class)));
        doReturn(httpUtil).when(bridgeHandler).getHttpUtil();
        doReturn(client).when(bridgeHandler).getConfigApiClient();
        bridge.setHandler(bridgeHandler);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);

        FroniusBatteryHandler handler = new FroniusBatteryHandler(
                ThingBuilder.create(FroniusBindingConstants.THING_TYPE_BATTERY, THING_UID).withBridge(BRIDGE_UID)
                        .withConfiguration(new Configuration(Map.of("batterySettingsRefreshInterval", 0)))
                        .withChannels(channels).build(),
                provider);
        handler.setCallback(callback);
        handler.initialize();
        return handler;
    }

    private void readBatterySettings(FroniusBatteryHandler handler) throws Exception {
        when(client.executeRequest(any(), any(), any(), any())).thenReturn("""
                {"_HYB_BACKUP_RESERVED_meta":{"validators":{"default":{"ranges":{"default_range":
                {"lowerBound":8,"upperBound":95}}}}}}
                """);
        FroniusBatteryControl control = handler.getBatteryControl();
        assertThrows(FroniusCommunicationException.class, Objects.requireNonNull(control)::getBatterySettings);
    }

    private void assertBounds(int minimum, int maximum) {
        StateDescription description = provider.getStateDescription(channel, original, null);
        assertNotNull(description);
        assertEquals(BigDecimal.valueOf(minimum), Objects.requireNonNull(description).getMinimum());
        assertEquals(BigDecimal.valueOf(maximum), description.getMaximum());
        assertEquals(BigDecimal.ONE, description.getStep());
        assertEquals("%d %%", description.getPattern());
        assertEquals(false, description.isReadOnly());
    }

    private void assertStaticDescription() {
        assertNull(provider.getStateDescription(channel, original, null));
    }

    @Test
    public void logsInWithAPasswordFromAnEnvironmentVariable() throws Exception {
        password = "${ENV:PATH}";
        readBatterySettings(initializeHandler(channel));
        ArgumentCaptor<FroniusConfigApiEndpoint> endpoint = ArgumentCaptor.forClass(FroniusConfigApiEndpoint.class);
        verify(client).executeRequest(endpoint.capture(), any(), any(), any());
        assertEquals(System.getenv("PATH"), endpoint.getValue().password());
    }

    @Test
    public void publishesDeviceBoundsOnce() throws Exception {
        FroniusBatteryHandler handler = initializeHandler(channel);
        readBatterySettings(handler);
        readBatterySettings(handler);
        assertBounds(8, 95);
        verify(eventPublisher, times(1)).post(any(Event.class));
    }

    @Test
    public void keepsTheStaticDescriptionUntilBoundsAreRead() throws Exception {
        initializeHandler(channel);
        assertStaticDescription();
    }

    @Test
    public void fallsBackToTheStaticDescriptionWhenDisposed() throws Exception {
        FroniusBatteryHandler handler = initializeHandler(channel);
        readBatterySettings(handler);
        FroniusBatteryControl replaced = Objects.requireNonNull(handler.getBatteryControl());
        handler.dispose();
        assertThrows(FroniusCommunicationException.class, replaced::getBatterySettings);
        assertStaticDescription();
    }

    @Test
    public void toleratesAMissingChannel() throws Exception {
        FroniusBatteryHandler handler = initializeHandler();
        assertDoesNotThrow(() -> readBatterySettings(handler));
        assertDoesNotThrow(handler::dispose);
        assertStaticDescription();
    }
}
