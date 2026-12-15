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
package org.openhab.binding.hassbridge.internal;

import static org.openhab.binding.hassbridge.internal.HassBridgeBindingConstants.*;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.hassbridge.internal.handler.HassBridgeBridgeHandler;
import org.openhab.binding.hassbridge.internal.handler.HassBridgeDeviceHandler;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.binding.BaseThingHandlerFactory;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerFactory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * The {@link HassBridgeHandlerFactory} is responsible for creating things and thing
 * handlers.
 *
 * @author Jimmy Tanagra - Initial contribution
 */
@NonNullByDefault
@Component(configurationPid = "binding.hassbridge", service = ThingHandlerFactory.class)
public class HassBridgeHandlerFactory extends BaseThingHandlerFactory {

    private static final Set<ThingTypeUID> SUPPORTED_THING_TYPES_UIDS = Set.of(THING_TYPE_BRIDGE, THING_TYPE_DEVICE);

    private final WebSocketFactory webSocketFactory;
    private final HassBridgeDynamicStateDescriptionProvider stateDescriptionProvider;
    private final HassBridgeDynamicCommandDescriptionProvider commandDescriptionProvider;

    @Activate
    public HassBridgeHandlerFactory(@Reference WebSocketFactory webSocketFactory,
            @Reference HassBridgeDynamicStateDescriptionProvider stateDescriptionProvider,
            @Reference HassBridgeDynamicCommandDescriptionProvider commandDescriptionProvider) {
        this.webSocketFactory = webSocketFactory;
        this.stateDescriptionProvider = stateDescriptionProvider;
        this.commandDescriptionProvider = commandDescriptionProvider;
    }

    @Override
    public boolean supportsThingType(ThingTypeUID thingTypeUID) {
        return SUPPORTED_THING_TYPES_UIDS.contains(thingTypeUID);
    }

    @Override
    protected @Nullable ThingHandler createHandler(Thing thing) {
        ThingTypeUID thingTypeUID = thing.getThingTypeUID();

        if (THING_TYPE_BRIDGE.equals(thingTypeUID) && thing instanceof Bridge bridge) {
            return new HassBridgeBridgeHandler(bridge, webSocketFactory);
        }
        if (THING_TYPE_DEVICE.equals(thingTypeUID)) {
            return new HassBridgeDeviceHandler(thing, stateDescriptionProvider, commandDescriptionProvider);
        }

        return null;
    }
}
