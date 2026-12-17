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
package org.openhab.binding.tplinksmarthome.internal;

import static org.openhab.binding.tplinksmarthome.internal.TPLinkSmartHomeBindingConstants.*;

import java.net.URI;
import java.util.Collection;
import java.util.Comparator;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.config.core.ConfigOptionProvider;
import org.openhab.core.config.core.ParameterOption;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingRegistry;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * Offers the TP-Link Account Things as the options of a device Thing's {@code account} parameter. The Main UI's Thing
 * picker lists only the Things in these options.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
@Component(service = ConfigOptionProvider.class)
public class TPLinkAccountOptionProvider implements ConfigOptionProvider {

    private final ThingRegistry thingRegistry;

    @Activate
    public TPLinkAccountOptionProvider(final @Reference ThingRegistry thingRegistry) {
        this.thingRegistry = thingRegistry;
    }

    @Override
    public @Nullable Collection<ParameterOption> getParameterOptions(final URI uri, final String param,
            final @Nullable String context, final @Nullable Locale locale) {
        if (!CONFIG_ACCOUNT.equals(param) || !isDeviceConfiguration(uri)) {
            return null;
        }
        return thingRegistry.stream().filter(thing -> THING_TYPE_ACCOUNT.equals(thing.getThingTypeUID()))
                .map(TPLinkAccountOptionProvider::option).sorted(Comparator.comparing(ParameterOption::getLabel))
                .toList();
    }

    /**
     * The UI asks for the options of a Thing type ({@code thing-type:tplinksmarthome:device-plug}) and, for an
     * existing Thing, of the Thing itself ({@code thing:tplinksmarthome:ep10:lamp}).
     */
    private static boolean isDeviceConfiguration(final URI uri) {
        final String part = uri.getSchemeSpecificPart();

        return part != null && switch (String.valueOf(uri.getScheme())) {
            case "thing-type" -> part.startsWith(BINDING_ID + ":device-");
            case "thing" -> part.startsWith(BINDING_ID + ":") && !part.startsWith(THING_TYPE_ACCOUNT.getAsString());
            default -> false;
        };
    }

    private static ParameterOption option(final Thing thing) {
        final String uid = thing.getUID().getAsString();
        final String label = thing.getLabel();

        return new ParameterOption(uid, label == null || label.isBlank() ? uid : label);
    }
}
