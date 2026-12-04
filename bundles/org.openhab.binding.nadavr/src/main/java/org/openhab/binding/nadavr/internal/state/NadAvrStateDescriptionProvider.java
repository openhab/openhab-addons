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
package org.openhab.binding.nadavr.internal.state;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseDynamicStateDescriptionProvider;
import org.openhab.core.thing.i18n.ChannelTypeI18nLocalizationService;
import org.openhab.core.thing.link.ItemChannelLinkRegistry;
import org.openhab.core.thing.type.DynamicStateDescriptionProvider;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * The {@link NadAvrStateDescriptionProvider} provides the options that depend on the receiver: input names, tuner
 * bands and tuner preset names.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@Component(service = { DynamicStateDescriptionProvider.class, NadAvrStateDescriptionProvider.class })
@NonNullByDefault
public class NadAvrStateDescriptionProvider extends BaseDynamicStateDescriptionProvider {

    @Activate
    public NadAvrStateDescriptionProvider(final @Reference EventPublisher eventPublisher,
            final @Reference ItemChannelLinkRegistry itemChannelLinkRegistry,
            final @Reference ChannelTypeI18nLocalizationService channelTypeI18nLocalizationService) {
        this.eventPublisher = eventPublisher;
        this.itemChannelLinkRegistry = itemChannelLinkRegistry;
        this.channelTypeI18nLocalizationService = channelTypeI18nLocalizationService;
    }

    /**
     * Removes the options of all channels of a thing, when its handler is disposed.
     *
     * @param thingUID the thing
     */
    public void removeOptions(ThingUID thingUID) {
        channelOptionsMap.keySet().removeIf(channelUID -> channelUID.getThingUID().equals(thingUID));
    }
}
