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
package org.openhab.binding.onkyo.internal;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.events.ThingEventFactory;
import org.openhab.core.thing.link.ItemChannelLinkRegistry;
import org.openhab.core.thing.type.DynamicStateDescriptionProvider;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateDescriptionFragment;
import org.openhab.core.types.StateDescriptionFragmentBuilder;
import org.openhab.core.types.StateOption;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;

/**
 * The {@link OnkyoStateDescriptionProvider} class is a dynamic provider of state options while leaving other state
 * description fields as original, and of receiver volume ranges.
 *
 * @author Gregory Moyer - Initial contribution
 * @author Stewart Cossey - Adapted for Onkyo Binding
 * @author Cody Cutrer - Dynamic volume ranges
 */
@Component(service = { DynamicStateDescriptionProvider.class, OnkyoStateDescriptionProvider.class })
@NonNullByDefault
public class OnkyoStateDescriptionProvider implements DynamicStateDescriptionProvider {
    private final Map<ChannelUID, List<StateOption>> channelOptionsMap = new ConcurrentHashMap<>();

    private final Map<ChannelUID, StateDescriptionFragment> volumeRanges = new ConcurrentHashMap<>();
    private final EventPublisher eventPublisher;
    private final ItemChannelLinkRegistry itemChannelLinkRegistry;

    @Activate
    public OnkyoStateDescriptionProvider(@Reference EventPublisher eventPublisher,
            @Reference ItemChannelLinkRegistry itemChannelLinkRegistry) {
        this.eventPublisher = eventPublisher;
        this.itemChannelLinkRegistry = itemChannelLinkRegistry;
    }

    public void setVolumeRange(ChannelUID channelUID, BigDecimal minimum, BigDecimal maximum, BigDecimal step) {
        StateDescriptionFragment range = StateDescriptionFragmentBuilder.create().withMinimum(minimum)
                .withMaximum(maximum).withStep(step).withPattern("%+.1f %unit%").build();
        StateDescriptionFragment previous = volumeRanges.put(channelUID, range);
        if (!range.equals(previous)) {
            eventPublisher.post(ThingEventFactory.createChannelDescriptionChangedEvent(channelUID,
                    itemChannelLinkRegistry.getLinkedItemNames(channelUID), range, previous));
        }
    }

    public void removeVolumeRanges(ThingUID thingUID) {
        volumeRanges.keySet().removeIf(uid -> uid.getThingUID().equals(thingUID));
    }

    public void setStateOptions(ChannelUID channelUID, List<StateOption> options) {
        channelOptionsMap.put(channelUID, options);
    }

    @Override
    public @Nullable StateDescription getStateDescription(Channel channel, @Nullable StateDescription original,
            @Nullable Locale locale) {
        StateDescriptionFragment range = volumeRanges.get(channel.getUID());
        if (range != null) {
            return range.toStateDescription();
        }
        List<StateOption> options = channelOptionsMap.get(channel.getUID());
        if (options == null) {
            return null;
        }

        StateDescriptionFragmentBuilder builder = (original == null) ? StateDescriptionFragmentBuilder.create()
                : StateDescriptionFragmentBuilder.create(original);
        return builder.withOptions(options).build().toStateDescription();
    }

    @Deactivate
    public void deactivate() {
        channelOptionsMap.clear();
        volumeRanges.clear();
    }
}
