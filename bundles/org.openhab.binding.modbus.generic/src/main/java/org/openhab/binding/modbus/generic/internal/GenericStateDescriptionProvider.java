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
package org.openhab.binding.modbus.generic.internal;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.type.DynamicStateDescriptionProvider;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateDescriptionFragment;
import org.openhab.core.types.StateDescriptionFragmentBuilder;
import org.osgi.service.component.annotations.Component;

/**
 * Gives the UI the limits and step that a channel's parameters define, so that sliders only offer
 * values that the channel writes.
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
@Component(service = { DynamicStateDescriptionProvider.class, GenericStateDescriptionProvider.class })
public class GenericStateDescriptionProvider implements DynamicStateDescriptionProvider {
    private final Map<ChannelUID, StateDescriptionFragment> fragments = new ConcurrentHashMap<>();

    /** Sets the description of a channel, or removes it if null. */
    public void set(ChannelUID uid, @Nullable StateDescriptionFragment fragment) {
        if (fragment != null) {
            fragments.put(uid, fragment);
        } else {
            fragments.remove(uid);
        }
    }

    /** Removes the descriptions of all channels of a Thing. */
    public void removeThing(ThingUID thing) {
        fragments.keySet().removeIf(uid -> uid.getThingUID().equals(thing));
    }

    @Override
    public @Nullable StateDescription getStateDescription(Channel channel, @Nullable StateDescription original,
            @Nullable Locale locale) {
        StateDescriptionFragment own = fragments.get(channel.getUID());
        if (own == null) {
            return null;
        }
        StateDescriptionFragmentBuilder builder = original != null ? StateDescriptionFragmentBuilder.create(original)
                : StateDescriptionFragmentBuilder.create();
        BigDecimal minimum = own.getMinimum();
        if (minimum != null) {
            builder.withMinimum(minimum);
        }
        BigDecimal maximum = own.getMaximum();
        if (maximum != null) {
            builder.withMaximum(maximum);
        }
        BigDecimal step = own.getStep();
        if (step != null) {
            builder.withStep(step);
        }
        return builder.build().toStateDescription();
    }
}
