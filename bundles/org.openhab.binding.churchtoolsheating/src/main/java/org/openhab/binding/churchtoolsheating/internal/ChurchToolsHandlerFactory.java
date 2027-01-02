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
package org.openhab.binding.churchtoolsheating.internal;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.events.Event;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.events.EventSubscriber;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.events.ItemStateChangedEvent;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseThingHandlerFactory;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerFactory;
import org.openhab.core.thing.link.ItemChannelLinkRegistry;
import org.openhab.core.types.State;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;

/**
 * The {@link ChurchToolsHandlerFactory} is responsible for creating things and
 * thing handlers.
 *
 * @author itseogo - Initial contribution
 */
@Component(configurationPid = "binding.churchtoolsheating", service = { ThingHandlerFactory.class,
        EventSubscriber.class }, immediate = true)
@NonNullByDefault
public class ChurchToolsHandlerFactory extends BaseThingHandlerFactory implements EventSubscriber {

    private final Map<ThingUID, RoomHeaterHandler> activeHandlers = new ConcurrentHashMap<>();

    private volatile @Nullable ItemChannelLinkRegistry linkRegistry;
    private volatile @Nullable EventPublisher eventPublisher;
    private volatile @Nullable ItemRegistry itemRegistry;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC)
    public void setItemChannelLinkRegistry(ItemChannelLinkRegistry linkRegistry) {
        this.linkRegistry = linkRegistry;
        for (RoomHeaterHandler handler : activeHandlers.values()) {
            handler.setItemChannelLinkRegistry(linkRegistry);
        }
    }

    public void unsetItemChannelLinkRegistry(ItemChannelLinkRegistry linkRegistry) {
        if (linkRegistry.equals(this.linkRegistry)) {
            this.linkRegistry = null;
            for (RoomHeaterHandler handler : activeHandlers.values()) {
                handler.setItemChannelLinkRegistry(null);
            }
        }
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC)
    public void setEventPublisher(EventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
        for (RoomHeaterHandler handler : activeHandlers.values()) {
            handler.setEventPublisher(eventPublisher);
        }
    }

    public void unsetEventPublisher(EventPublisher eventPublisher) {
        if (eventPublisher.equals(this.eventPublisher)) {
            this.eventPublisher = null;
            for (RoomHeaterHandler handler : activeHandlers.values()) {
                handler.setEventPublisher(null);
            }
        }
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC)
    public void setItemRegistry(ItemRegistry itemRegistry) {
        this.itemRegistry = itemRegistry;
        for (RoomHeaterHandler handler : activeHandlers.values()) {
            handler.setItemRegistry(itemRegistry);
        }
    }

    public void unsetItemRegistry(ItemRegistry itemRegistry) {
        if (itemRegistry.equals(this.itemRegistry)) {
            this.itemRegistry = null;
            for (RoomHeaterHandler handler : activeHandlers.values()) {
                handler.setItemRegistry(null);
            }
        }
    }

    @Override
    public boolean supportsThingType(ThingTypeUID thingTypeUID) {
        return ChurchToolsHeatingBindingConstants.THING_TYPE_API.equals(thingTypeUID)
                || ChurchToolsHeatingBindingConstants.THING_TYPE_ROOM_HEATER.equals(thingTypeUID);
    }

    @Override
    protected @Nullable ThingHandler createHandler(Thing thing) {
        ThingTypeUID thingTypeUID = thing.getThingTypeUID();

        if (ChurchToolsHeatingBindingConstants.THING_TYPE_API.equals(thingTypeUID)) {
            return new ChurchToolsBridgeHandler((Bridge) thing);
        } else if (ChurchToolsHeatingBindingConstants.THING_TYPE_ROOM_HEATER.equals(thingTypeUID)) {
            RoomHeaterHandler handler = new RoomHeaterHandler(thing);
            handler.setItemChannelLinkRegistry(this.linkRegistry);
            handler.setEventPublisher(this.eventPublisher);
            handler.setItemRegistry(this.itemRegistry);
            activeHandlers.put(thing.getUID(), handler);
            return handler;
        }

        return null;
    }

    @Override
    protected void removeHandler(ThingHandler thingHandler) {
        if (thingHandler instanceof RoomHeaterHandler) {
            activeHandlers.remove(thingHandler.getThing().getUID());
        }
        super.removeHandler(thingHandler);
    }

    @Override
    public Set<String> getSubscribedEventTypes() {
        return Set.of(ItemStateChangedEvent.TYPE);
    }

    @Override
    public void receive(Event event) {
        if (event instanceof ItemStateChangedEvent stateChangedEvent) {
            String source = event.getSource();
            if (source != null && source.contains("churchtoolsheating")) {
                // Ignore state changes emitted directly by our own binding channels
                return;
            }
            String itemName = stateChangedEvent.getItemName();
            State newState = stateChangedEvent.getItemState();

            Set<ThingUID> handledThings = new HashSet<>();
            ItemChannelLinkRegistry registry = this.linkRegistry;
            if (registry != null) {
                Set<ChannelUID> boundChannels = registry.getBoundChannels(itemName);
                for (ChannelUID channelUID : boundChannels) {
                    RoomHeaterHandler handler = activeHandlers.get(channelUID.getThingUID());
                    if (handler != null) {
                        handledThings.add(channelUID.getThingUID());
                        handler.processChannelState(channelUID.getId(), newState, false);
                    }
                }
            }

            for (Map.Entry<ThingUID, RoomHeaterHandler> entry : activeHandlers.entrySet()) {
                if (!handledThings.contains(entry.getKey())) {
                    entry.getValue().onItemNameStateChanged(itemName, newState);
                }
            }
        }
    }
}
