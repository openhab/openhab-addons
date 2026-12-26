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
package org.openhab.binding.matter.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.openhab.binding.matter.internal.actions.MatterTimeSyncActions;
import org.openhab.binding.matter.internal.client.MatterWebsocketService;
import org.openhab.binding.matter.internal.handler.NodeHandler;
import org.openhab.binding.matter.internal.util.TranslationService;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.component.ComponentContext;

/**
 * Tests registration of dynamically available thing handler services through the real
 * {@link org.openhab.core.thing.binding.BaseThingHandlerFactory} registration path.
 *
 * @author Maciej Pham - Initial contribution
 */
@NonNullByDefault
public class MatterHandlerFactoryTest {

    @Mock
    @NonNullByDefault({})
    private ComponentContext componentContext;
    @Mock
    @NonNullByDefault({})
    private BundleContext bundleContext;

    @NonNullByDefault({})
    private TestableMatterHandlerFactory factory;

    @BeforeEach
    public void setUp() {
        MockitoAnnotations.openMocks(this);
        when(componentContext.getBundleContext()).thenReturn(bundleContext);
        factory = new TestableMatterHandlerFactory(mock(MatterWebsocketService.class),
                mock(MatterStateDescriptionOptionProvider.class), mock(MatterChannelTypeProvider.class),
                mock(MatterConfigDescriptionProvider.class), mock(TranslationService.class),
                mock(MatterFirmwareProvider.class), mock(TimeZoneProvider.class));
        factory.activateForTest(componentContext);
    }

    @AfterEach
    public void tearDown() {
        factory.deactivateForTest(componentContext);
    }

    @Test
    public void registersNoArgumentActionWhenNoServiceInstanceIsRegistered() {
        when(bundleContext.getServiceReference(MatterTimeSyncActions.class)).thenReturn(null);
        ServiceRegistration<?> registration = mock(ServiceRegistration.class);
        doReturn(registration).when(bundleContext).registerService(any(String[].class), any(Object.class), any());

        ThingHandler handler = handler();

        factory.registerService(handler, MatterTimeSyncActions.class);

        ArgumentCaptor<Object> registered = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<String[]> serviceNames = ArgumentCaptor.forClass(String[].class);
        verify(bundleContext).registerService(serviceNames.capture(), registered.capture(), isNull());
        assertArrayEquals(new String[] { ThingActions.class.getCanonicalName() }, serviceNames.getValue());
        MatterTimeSyncActions action = assertInstanceOf(MatterTimeSyncActions.class, registered.getValue());
        assertSame(handler, action.getThingHandler());
    }

    private static ThingHandler handler() {
        NodeHandler handler = mock(NodeHandler.class);
        Bridge thing = mock(Bridge.class);
        when(handler.getThing()).thenReturn(thing);
        when(thing.getUID()).thenReturn(new ThingUID("matter:node:main:42"));
        return handler;
    }

    private static class TestableMatterHandlerFactory extends MatterHandlerFactory {
        TestableMatterHandlerFactory(MatterWebsocketService websocketService,
                MatterStateDescriptionOptionProvider stateDescriptionProvider,
                MatterChannelTypeProvider channelGroupTypeProvider,
                MatterConfigDescriptionProvider configDescriptionProvider, TranslationService translationService,
                MatterFirmwareProvider firmwareProvider, TimeZoneProvider timeZoneProvider) {
            super(websocketService, stateDescriptionProvider, channelGroupTypeProvider, configDescriptionProvider,
                    translationService, firmwareProvider, timeZoneProvider);
        }

        void activateForTest(ComponentContext componentContext) {
            super.activate(componentContext);
        }

        void deactivateForTest(ComponentContext componentContext) {
            super.deactivate(componentContext);
        }
    }
}
