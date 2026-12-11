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
package org.openhab.binding.yamahareceiver.internal;

import static java.util.Objects.requireNonNull;
import static org.mockito.Mockito.*;
import static org.openhab.binding.yamahareceiver.internal.YamahaReceiverBindingConstants.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.yamahareceiver.internal.handler.YamahaZoneThingHandler;
import org.openhab.binding.yamahareceiver.internal.state.AvailableInputState;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelTypeUID;

/**
 * Tests updates of the available zone inputs.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class YamahaZoneInputsTest {

    @Test
    void updatesThingOnlyWhenAvailableInputsChange() {
        ThingTypeUID thingType = new ThingTypeUID(BINDING_ID, "zone");
        ThingUID uid = new ThingUID(thingType, "zone");
        ChannelTypeUID inputType = new ChannelTypeUID(BINDING_ID, CHANNEL_INPUT_TYPE_AVAILABLE + uid.getId());
        ChannelUID inputChannel = new ChannelUID(uid, CHANNEL_GROUP_ZONE, CHANNEL_INPUT);
        Thing thing = ThingBuilder.create(thingType, uid)
                .withChannel(ChannelBuilder.create(inputChannel, "String").withType(inputType).build()).build();
        var handler = new YamahaZoneThingHandler(thing);
        ThingHandlerCallback callback = requireNonNull(mock(ThingHandlerCallback.class));
        handler.setCallback(callback);
        new ChannelsTypeProviderAvailableInputs().setThingHandler(handler);

        AvailableInputState inputs = new AvailableInputState();
        inputs.availableInputs.put("HDMI_1", "TV");
        handler.availableInputsChanged(inputs);
        handler.availableInputsChanged(inputs);
        verify(callback, times(1)).thingUpdated(any());

        inputs.availableInputs.put("HDMI_1", "Media player");
        handler.availableInputsChanged(inputs);
        verify(callback, times(2)).thingUpdated(any());
    }
}
