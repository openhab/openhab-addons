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
package org.openhab.binding.ambeo.internal;

import static org.openhab.binding.ambeo.internal.AmbeoBindingConstants.*;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.binding.BaseThingHandlerFactory;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerFactory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * The {@link AmbeoHandlerFactory} is responsible for creating things and thing
 * handlers.
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
@Component(configurationPid = "binding.ambeo", service = ThingHandlerFactory.class)
public class AmbeoHandlerFactory extends BaseThingHandlerFactory {

    private static final Set<ThingTypeUID> SUPPORTED_THING_TYPES_UIDS = Set.of(THING_TYPE_SOUNDBAR);

    private final HttpClientFactory httpClientFactory;
    private final AmbeoStateDescriptionProvider stateDescriptionProvider;
    private final AmbeoCommandDescriptionProvider commandDescriptionProvider;

    @Activate
    public AmbeoHandlerFactory(final @Reference HttpClientFactory httpClientFactory,
            final @Reference AmbeoStateDescriptionProvider stateDescriptionProvider,
            final @Reference AmbeoCommandDescriptionProvider commandDescriptionProvider) {
        this.httpClientFactory = httpClientFactory;
        this.stateDescriptionProvider = stateDescriptionProvider;
        this.commandDescriptionProvider = commandDescriptionProvider;
    }

    @Override
    public boolean supportsThingType(ThingTypeUID thingTypeUID) {
        return SUPPORTED_THING_TYPES_UIDS.contains(thingTypeUID);
    }

    @Override
    protected @Nullable ThingHandler createHandler(Thing thing) {
        if (THING_TYPE_SOUNDBAR.equals(thing.getThingTypeUID())) {
            return new AmbeoHandler(thing, httpClientFactory.getCommonHttpClient(), stateDescriptionProvider,
                    commandDescriptionProvider);
        }
        return null;
    }
}
