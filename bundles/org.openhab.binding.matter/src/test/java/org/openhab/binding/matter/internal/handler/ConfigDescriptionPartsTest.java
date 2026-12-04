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
package org.openhab.binding.matter.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.openhab.binding.matter.internal.MatterBindingConstants;
import org.openhab.binding.matter.internal.MatterChannelTypeProvider;
import org.openhab.binding.matter.internal.MatterConfigDescriptionProvider;
import org.openhab.binding.matter.internal.MatterStateDescriptionOptionProvider;
import org.openhab.binding.matter.internal.bridge.MatterBridgeClient;
import org.openhab.binding.matter.internal.controller.devices.converter.TestMatterBaseThingHandler;
import org.openhab.binding.matter.internal.util.TranslationService;
import org.openhab.core.config.core.ConfigDescription;
import org.openhab.core.config.core.ConfigDescriptionBuilder;
import org.openhab.core.config.core.ConfigDescriptionParameter;
import org.openhab.core.config.core.ConfigDescriptionParameter.Type;
import org.openhab.core.config.core.ConfigDescriptionParameterBuilder;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.binding.BaseThingHandlerFactory;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests for the config descriptions published by {@link MatterBaseThingHandler}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class ConfigDescriptionPartsTest {
    @Mock
    @NonNullByDefault({})
    private BaseThingHandlerFactory thingHandlerFactory;
    @Mock
    @NonNullByDefault({})
    private MatterStateDescriptionOptionProvider stateDescriptionProvider;
    @Mock
    @NonNullByDefault({})
    private MatterChannelTypeProvider channelTypeProvider;
    @Mock
    @NonNullByDefault({})
    private MatterConfigDescriptionProvider configDescriptionProvider;
    @Mock
    @NonNullByDefault({})
    private TranslationService translationService;
    @Mock
    @NonNullByDefault({})
    private ThingHandlerCallback callback;
    @NonNullByDefault({})
    private TestMatterBaseThingHandler handler;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        handler = new TestMatterBaseThingHandler(new MatterBridgeClient(), thingHandlerFactory,
                stateDescriptionProvider, channelTypeProvider, configDescriptionProvider, translationService);
    }

    @Test
    void testPartsWithDifferentKeysAreMergedInOrder() {
        handler.addConfigDescription("a", part("first"));
        handler.addConfigDescription("b", part("second"));
        assertEquals(List.of("first", "second"), publishedParameterNames());
    }

    @Test
    void testPartWithTheSameKeyReplacesItAndKeepsItsPlace() {
        handler.addConfigDescription("a", part("first"));
        handler.addConfigDescription("b", part("second"));
        handler.addConfigDescription("a", part("replaced"));
        assertEquals(List.of("replaced", "second"), publishedParameterNames());
    }

    @Test
    void testRemovalRemovesTheThingAndChannelConfigDescriptions() throws URISyntaxException {
        handler.setCallback(callback);
        ChannelUID channelUID = new ChannelUID(handler.getThing().getUID(), "1", "levelcontrol-level");
        addDefaultTransitionTime(channelUID);

        handler.handleRemoval();
        verify(configDescriptionProvider).removeConfigDescription(handler.getConfigDescriptionURI());
        verify(configDescriptionProvider).removeConfigDescription(channelURI(channelUID));
    }

    @Test
    void testRebuildRemovesOnlyChannelConfigDescriptionsThatWereNotAddedAgain() throws URISyntaxException {
        ChannelUID kept = new ChannelUID(handler.getThing().getUID(), "1", "levelcontrol-level");
        ChannelUID gone = new ChannelUID(handler.getThing().getUID(), "2", "levelcontrol-level");
        addDefaultTransitionTime(kept);
        addDefaultTransitionTime(gone);

        Set<URI> previous = ((MatterBaseThingHandler) handler).beginChannelConfigDescriptionRebuild();
        addDefaultTransitionTime(kept);
        ((MatterBaseThingHandler) handler).endChannelConfigDescriptionRebuild(previous, true);

        verify(configDescriptionProvider).removeConfigDescription(channelURI(gone));
        verify(configDescriptionProvider, never()).removeConfigDescription(channelURI(kept));
    }

    @Test
    void testFailedRebuildKeepsTrackingChannelConfigDescriptions() throws URISyntaxException {
        handler.setCallback(callback);
        ChannelUID channelUID = new ChannelUID(handler.getThing().getUID(), "1", "levelcontrol-level");
        addDefaultTransitionTime(channelUID);

        Set<URI> previous = ((MatterBaseThingHandler) handler).beginChannelConfigDescriptionRebuild();
        ((MatterBaseThingHandler) handler).endChannelConfigDescriptionRebuild(previous, false);
        verify(configDescriptionProvider, never()).removeConfigDescription(any());

        handler.handleRemoval();
        verify(configDescriptionProvider).removeConfigDescription(channelURI(channelUID));
    }

    private void addDefaultTransitionTime(ChannelUID channelUID) {
        handler.addChannelConfigDescription(channelUID,
                List.of(ConfigDescriptionParameterBuilder.create("defaultTransitionTime", Type.DECIMAL).build()));
    }

    private URI channelURI(ChannelUID channelUID) throws URISyntaxException {
        return new URI(MatterBindingConstants.CONFIG_DESCRIPTION_URI_CHANNEL_PREFIX, channelUID.getAsString(), null);
    }

    private ConfigDescription part(String parameterName) {
        return ConfigDescriptionBuilder.create(handler.getConfigDescriptionURI())
                .withParameter(ConfigDescriptionParameterBuilder.create(parameterName, Type.TEXT).build()).build();
    }

    private List<String> publishedParameterNames() {
        ArgumentCaptor<ConfigDescription> captor = ArgumentCaptor.forClass(ConfigDescription.class);
        verify(configDescriptionProvider, atLeastOnce()).addConfigDescription(captor.capture());
        return captor.getValue().getParameters().stream().map(ConfigDescriptionParameter::getName).toList();
    }
}
