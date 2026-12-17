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
package org.openhab.binding.mhiwfrac.internal;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.mhiwfrac.internal.handler.MhiWfracHandler;
import org.openhab.binding.mhiwfrac.internal.protocol.HttpWfracTransport;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.storage.Storage;
import org.openhab.core.storage.StorageService;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.binding.BaseThingHandlerFactory;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerFactory;
import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates the handlers of the aircon things, and the HTTP client, storage and virtual threads they share. The client
 * is the binding's own: it accepts the modules' self-signed certificates (see {@link HttpWfracTransport}).
 *
 * @author Thomas May - Initial contribution
 */
@Component(service = ThingHandlerFactory.class)
@NonNullByDefault
public class MhiWfracHandlerFactory extends BaseThingHandlerFactory {
    private final Logger logger = LoggerFactory.getLogger(MhiWfracHandlerFactory.class);
    private final TimeZoneProvider timeZoneProvider;
    private final HttpClient httpClient;
    private final Storage<String> storage;
    /** Virtual threads for the blocking module I/O, so it holds none of openHAB's shared threads. */
    private final ExecutorService io = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("OH-binding-" + MhiWfracBindingConstants.BINDING_ID + "-", 0).factory());

    @Activate
    public MhiWfracHandlerFactory(@Reference TimeZoneProvider timeZoneProvider,
            @Reference HttpClientFactory httpClientFactory, @Reference StorageService storageService) {
        this.timeZoneProvider = timeZoneProvider;
        this.storage = storageService.getStorage(MhiWfracBindingConstants.BINDING_ID, String.class.getClassLoader());
        this.httpClient = httpClientFactory.createHttpClient(MhiWfracBindingConstants.BINDING_ID,
                HttpWfracTransport.sslContextFactory());
        try {
            httpClient.start();
        } catch (Exception e) { // declared by HttpClient.start()
            throw new IllegalStateException("Could not start the HTTP client", e);
        }
    }

    @Override
    @Deactivate
    protected void deactivate(ComponentContext componentContext) {
        super.deactivate(componentContext);
        io.shutdownNow();
        try {
            httpClient.stop();
        } catch (Exception e) { // declared by HttpClient.stop()
            logger.debug("Stopping the HTTP client failed: {}", e.getMessage());
        }
    }

    @Override
    public boolean supportsThingType(ThingTypeUID thingTypeUID) {
        return MhiWfracBindingConstants.SUPPORTED_THING_TYPES.contains(thingTypeUID);
    }

    @Override
    protected @Nullable ThingHandler createHandler(Thing thing) {
        if (MhiWfracBindingConstants.THING_TYPE_AIRCON.equals(thing.getThingTypeUID())) {
            return new MhiWfracHandler(thing, timeZoneProvider, httpClient, storage, io);
        }
        return null;
    }
}
