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
package org.openhab.binding.fronius.internal;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.binding.BaseDynamicStateDescriptionProvider;
import org.openhab.core.thing.events.ThingEventFactory;
import org.openhab.core.thing.i18n.ChannelTypeI18nLocalizationService;
import org.openhab.core.thing.link.ItemChannelLinkRegistry;
import org.openhab.core.thing.type.DynamicStateDescriptionProvider;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateDescriptionFragment;
import org.openhab.core.types.StateDescriptionFragmentBuilder;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * The {@link FroniusDynamicStateDescriptionProvider} replaces the minimum and maximum of a channel's state description
 * with the bounds published by the inverter.
 *
 * @author Abd Alrahman Qaroot - Initial contribution
 */
@NonNullByDefault
@Component(service = { DynamicStateDescriptionProvider.class, FroniusDynamicStateDescriptionProvider.class })
public class FroniusDynamicStateDescriptionProvider extends BaseDynamicStateDescriptionProvider {

    private final Map<ChannelUID, StateDescriptionFragment> bounds = new ConcurrentHashMap<>();

    @Activate
    public FroniusDynamicStateDescriptionProvider(final @Reference EventPublisher eventPublisher,
            final @Reference ItemChannelLinkRegistry itemChannelLinkRegistry,
            final @Reference ChannelTypeI18nLocalizationService channelTypeI18nLocalizationService) {
        this.eventPublisher = eventPublisher;
        this.itemChannelLinkRegistry = itemChannelLinkRegistry;
        this.channelTypeI18nLocalizationService = channelTypeI18nLocalizationService;
    }

    @Override
    public @Nullable StateDescription getStateDescription(Channel channel, @Nullable StateDescription original,
            @Nullable Locale locale) {
        StateDescriptionFragment fragment = bounds.get(channel.getUID());
        BigDecimal minimum = fragment == null ? null : fragment.getMinimum();
        BigDecimal maximum = fragment == null ? null : fragment.getMaximum();
        if (minimum == null || maximum == null) {
            return super.getStateDescription(channel, original, locale);
        }
        StateDescriptionFragmentBuilder builder = original == null ? StateDescriptionFragmentBuilder.create()
                : StateDescriptionFragmentBuilder.create(original);
        return builder.withMinimum(minimum).withMaximum(maximum).build().toStateDescription();
    }

    /**
     * Sets the minimum and maximum of the state description of the given channel.
     *
     * @param channelUID the channel
     * @param minimum the minimum value
     * @param maximum the maximum value
     */
    public void setBounds(ChannelUID channelUID, int minimum, int maximum) {
        StateDescriptionFragment fragment = StateDescriptionFragmentBuilder.create()
                .withMinimum(BigDecimal.valueOf(minimum)).withMaximum(BigDecimal.valueOf(maximum)).build();
        StateDescriptionFragment oldFragment = bounds.put(channelUID, fragment);
        if (!fragment.equals(oldFragment)) {
            postDescriptionChangedEvent(channelUID, fragment, oldFragment);
        }
    }

    /**
     * Restores the state description of the channel type for the given channel.
     *
     * @param channelUID the channel
     */
    public void removeBounds(ChannelUID channelUID) {
        StateDescriptionFragment oldFragment = bounds.remove(channelUID);
        if (oldFragment != null) {
            postDescriptionChangedEvent(channelUID, StateDescriptionFragmentBuilder.create().build(), oldFragment);
        }
    }

    private void postDescriptionChangedEvent(ChannelUID channelUID, StateDescriptionFragment fragment,
            @Nullable StateDescriptionFragment oldFragment) {
        ItemChannelLinkRegistry registry = itemChannelLinkRegistry;
        postEvent(ThingEventFactory.createChannelDescriptionChangedEvent(channelUID,
                registry != null ? registry.getLinkedItemNames(channelUID) : Set.of(), fragment, oldFragment));
    }
}
