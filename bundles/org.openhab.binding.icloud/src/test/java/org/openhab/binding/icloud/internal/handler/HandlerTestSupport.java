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
package org.openhab.binding.icloud.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.icloud.internal.FindMyIPhoneServiceManager;
import org.openhab.binding.icloud.internal.ICloudService;
import org.openhab.binding.icloud.internal.auth.AuthResult;
import org.openhab.binding.icloud.internal.auth.Delivery;
import org.openhab.binding.icloud.internal.auth.PendingInfo;
import org.openhab.binding.icloud.internal.auth.TrustedDeviceChallenge;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.storage.Storage;
import org.openhab.core.test.storage.VolatileStorage;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;

/**
 * Common setup of the handler tests: a handler on a mocked {@link ICloudService} and a mocked callback.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
abstract class HandlerTestSupport {

    static final ThingTypeUID BRIDGE_TYPE = new ThingTypeUID("icloud", "account");
    static final String DEVICE_DATA = """
            {"statusCode":"200","content":[{"deviceDiscoveryId":"device-1","name":"Phone","deviceStatus":"200",\
            "batteryLevel":0.5,"batteryStatus":"Charging"}]}
            """;
    static final ThingStatusInfo UNKNOWN = new ThingStatusInfo(ThingStatus.UNKNOWN, ThingStatusDetail.NONE, null);
    static final ThingStatusInfo ONLINE = new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
    static final AuthResult DEVICE_PENDING = new AuthResult.CodeRequired(new PendingInfo(Delivery.APPLE_DEVICE, null));

    final ICloudService service = mock(ICloudService.class);
    final FindMyIPhoneServiceManager devices = mock(FindMyIPhoneServiceManager.class);
    final TrustedDeviceChallenge challenge = mock(TrustedDeviceChallenge.class);
    final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    final Storage<String> storage = new VolatileStorage<>();
    Bridge bridge = BridgeBuilder.create(BRIDGE_TYPE, new ThingUID(BRIDGE_TYPE, "test")).build();
    ICloudAccountBridgeHandler handler = new ICloudAccountBridgeHandler(bridge, storage);

    @BeforeEach
    void setUpSupport() throws Exception {
        when(service.getDevices()).thenReturn(devices);
        when(devices.refreshClient()).thenReturn(DEVICE_DATA);
    }

    @AfterEach
    void tearDownSupport() {
        handler.dispose();
    }

    void createHandler(@Nullable String password, @Nullable String code) {
        Configuration config = new Configuration();
        config.put("appleId", "user@example.com");
        if (password != null) {
            config.put("password", password);
        }
        if (code != null) {
            config.put("code", code);
        }
        bridge = BridgeBuilder.create(BRIDGE_TYPE, new ThingUID(BRIDGE_TYPE, "test")).withConfiguration(config).build();
        handler = new ICloudAccountBridgeHandler(bridge, storage) {
            @Override
            ICloudService createICloudService(String appleId, String password) {
                return service;
            }
        };
        handler.setCallback(callback);
    }

    /** Stubs a login that opens a challenge. */
    void requireTwoFa() throws Exception {
        when(service.authenticate()).thenReturn(DEVICE_PENDING);
        when(service.openChallenge()).thenReturn(challenge);
    }

    /** Initializes the handler and waits (bounded) until the async init has finished. */
    void initAndWait() throws Exception {
        handler.initialize();
        waitForInit();
    }

    void waitForInit() throws Exception {
        ScheduledFuture<?> task = handler.initTask;
        assertNotNull(task);
        task.get(10, TimeUnit.SECONDS);
    }

    /** Polls a condition for at most ten seconds. */
    static void awaitTrue(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < end, "condition not reached in time");
            Thread.sleep(10);
        }
    }

    List<ThingStatusInfo> statuses() {
        ArgumentCaptor<ThingStatusInfo> captor = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback, atLeast(0)).statusUpdated(any(Thing.class), captor.capture());
        return captor.getAllValues();
    }

    ThingStatusInfo lastStatus() {
        List<ThingStatusInfo> all = statuses();
        return all.get(all.size() - 1);
    }

    static ThingStatusInfo offline(ThingStatusDetail detail, String description) {
        return new ThingStatusInfo(ThingStatus.OFFLINE, detail, description);
    }

    /** The English sentence of the last status description. */
    String lastText() {
        String description = lastStatus().getDescription();
        return description == null ? "" : StatusTextResolver.resolve(description);
    }
}
