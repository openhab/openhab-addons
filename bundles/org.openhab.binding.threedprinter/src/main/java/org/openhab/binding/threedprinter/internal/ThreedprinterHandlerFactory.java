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
package org.openhab.binding.threedprinter.internal;

import static org.openhab.binding.threedprinter.internal.ThreedprinterBindingConstants.*;

import java.time.Clock;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.threedprinter.internal.handler.KlipperHandler;
import org.openhab.binding.threedprinter.internal.handler.OctoPrintHandler;
import org.openhab.binding.threedprinter.internal.handler.PrusaLinkHandler;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.binding.BaseThingHandlerFactory;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerFactory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * Factory for creating 3D printer thing handlers.
 *
 * @author Scott Hanson - Initial contribution
 */
@NonNullByDefault
@Component(configurationPid = "binding.threedprinter", service = ThingHandlerFactory.class)
public class ThreedprinterHandlerFactory extends BaseThingHandlerFactory {

    private static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_PRUSALINK, THING_TYPE_KLIPPER,
            THING_TYPE_OCTOPRINT);

    private final HttpClient httpClient;
    private final WebSocketFactory webSockets;
    private final TranslationProvider i18n;
    private final LocaleProvider localeProvider;

    @Activate
    public ThreedprinterHandlerFactory(@Reference HttpClientFactory httpClientFactory,
            @Reference WebSocketFactory webSockets, @Reference TranslationProvider i18n,
            @Reference LocaleProvider localeProvider) {
        this.httpClient = httpClientFactory.getCommonHttpClient();
        this.webSockets = webSockets;
        this.i18n = i18n;
        this.localeProvider = localeProvider;
    }

    @Override
    public boolean supportsThingType(ThingTypeUID thingTypeUID) {
        return SUPPORTED_THING_TYPES.contains(thingTypeUID);
    }

    @Override
    protected @Nullable ThingHandler createHandler(Thing thing) {
        ThingTypeUID uid = thing.getThingTypeUID();
        if (THING_TYPE_PRUSALINK.equals(uid)) {
            return new PrusaLinkHandler(thing, httpClient);
        }
        if (THING_TYPE_KLIPPER.equals(uid)) {
            return new KlipperHandler(thing, httpClient, webSockets.getCommonWebSocketClient(), Clock.systemUTC(), i18n,
                    localeProvider);
        }
        if (THING_TYPE_OCTOPRINT.equals(uid)) {
            return new OctoPrintHandler(thing, httpClient);
        }
        return null;
    }
}
