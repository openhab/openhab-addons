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
package org.openhab.binding.moonraker.internal;

import java.time.Clock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.moonraker.internal.handler.PrinterHandler;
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
 * Creates printer handlers using the openHAB networking services.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@Component(configurationPid = "binding.moonraker", service = ThingHandlerFactory.class)
@NonNullByDefault
public final class MoonrakerHandlerFactory extends BaseThingHandlerFactory {
    private final HttpClientFactory httpClients;
    private final WebSocketFactory webSockets;
    private final TranslationProvider i18n;
    private final LocaleProvider localeProvider;

    @Activate
    public MoonrakerHandlerFactory(@Reference HttpClientFactory httpClients, @Reference WebSocketFactory webSockets,
            @Reference TranslationProvider i18n, @Reference LocaleProvider localeProvider) {
        this.httpClients = httpClients;
        this.webSockets = webSockets;
        this.i18n = i18n;
        this.localeProvider = localeProvider;
    }

    @Override
    public boolean supportsThingType(ThingTypeUID uid) {
        return MoonrakerBindingConstants.PRINTER.equals(uid);
    }

    @Override
    protected @Nullable ThingHandler createHandler(Thing thing) {
        return supportsThingType(thing.getThingTypeUID()) ? new PrinterHandler(thing, httpClients.getCommonHttpClient(),
                webSockets.getCommonWebSocketClient(), Clock.systemUTC(), i18n, localeProvider) : null;
    }
}
