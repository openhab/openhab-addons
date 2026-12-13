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
package org.openhab.binding.viessmann.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ScheduledFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.Test;
import org.openhab.binding.viessmann.internal.api.ViessmannApi;
import org.openhab.binding.viessmann.internal.dto.installation.Data;
import org.openhab.binding.viessmann.internal.dto.installation.Gateway;
import org.openhab.binding.viessmann.internal.dto.installation.InstallationDTO;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.storage.Storage;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ThingStatusInfoBuilder;
import org.openhab.core.thing.link.ItemChannelLinkRegistry;

/**
 * Tests account login recovery.
 *
 * @author Ronny Grun - Initial contribution
 */
@NonNullByDefault
class ViessmannAccountHandlerTest {
    @Test
    void retriesLoginWithIncreasingDelayAndStopsAfterRecovery() {
        LoginFixture fixture = new LoginFixture();
        when(fixture.api.doAuthorize()).thenReturn(false, false, true);
        Gateway gateway = new Gateway();
        gateway.serial = "gateway";
        gateway.gatewayType = "type";
        Data installation = new Data();
        installation.id = 1;
        installation.gateways = List.of(gateway);
        InstallationDTO installations = new InstallationDTO();
        installations.data = List.of(installation);
        when(fixture.api.getInstallationsAndGateways(fixture.handler)).thenReturn(installations);

        try {
            fixture.handler.initialize();
            fixture.tasks.remove().run();
            fixture.tasks.remove().run();
            fixture.tasks.remove().run();

            assertEquals(List.of(0L, 15L, 30L), fixture.delays);
            assertEquals(List.of("gateway"), List.copyOf(fixture.handler.getSerialToInstallationId().keySet()));
            verify(fixture.callback).statusUpdated(eq(fixture.bridge),
                    argThat(status -> status.getStatus() == ThingStatus.ONLINE));
        } finally {
            fixture.handler.dispose();
        }
    }

    @Test
    void cancelsPendingRetryAndIgnoresItAfterDisposal() {
        LoginFixture fixture = new LoginFixture();
        fixture.handler.initialize();
        fixture.tasks.remove().run();

        fixture.handler.dispose();
        fixture.tasks.remove().run();

        verify(fixture.job).cancel(true);
        verify(fixture.api).doAuthorize();
        assertEquals(List.of(0L, 15L), fixture.delays);
    }

    @Test
    void ignoresAuthStatusFromRetryAfterApiReplacement() {
        LoginFixture fixture = new LoginFixture();
        ViessmannApi replacement = mock(ViessmannApi.class);
        doReturn(fixture.api, replacement).when(fixture.handler).createApi();
        when(fixture.api.doAuthorize()).thenReturn(false).thenAnswer(call -> {
            fixture.handler.dispose();
            fixture.handler.initialize();
            clearInvocations(fixture.callback);

            fixture.handler.updateAuthStatus(fixture.api, ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR,
                    "Old login failed");
            fixture.handler.updateAuthStatus(fixture.api, ThingStatus.ONLINE, null, null);
            verifyNoInteractions(fixture.callback);

            fixture.handler.updateAuthStatus(replacement, ThingStatus.ONLINE, null, null);
            verify(fixture.callback).statusUpdated(eq(fixture.bridge),
                    argThat(status -> status.getStatus() == ThingStatus.ONLINE));
            return false;
        });
        try {
            fixture.handler.initialize();
            fixture.tasks.remove().run();
            fixture.tasks.remove().run();
            verify(fixture.api, times(2)).doAuthorize();
        } finally {
            fixture.handler.dispose();
        }
    }

    private static class LoginFixture {
        final Bridge bridge = mock(Bridge.class);
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final ViessmannApi api = mock(ViessmannApi.class);
        final ScheduledFuture<?> job = mock(ScheduledFuture.class);
        final Queue<Runnable> tasks = new ArrayDeque<>();
        final List<Long> delays = new ArrayList<>();
        final ViessmannAccountHandler handler;

        @SuppressWarnings("unchecked")
        LoginFixture() {
            when(bridge.getConfiguration()).thenReturn(new Configuration());
            when(bridge.getStatusInfo())
                    .thenReturn(ThingStatusInfoBuilder.create(ThingStatus.UNKNOWN, ThingStatusDetail.NONE).build());
            handler = spy(new ViessmannAccountHandler(bridge, mock(Storage.class), mock(HttpClient.class),
                    "http://localhost", mock(ItemChannelLinkRegistry.class)));
            handler.setCallback(callback);
            doReturn(api).when(handler).createApi();
            doAnswer(call -> {
                tasks.add(call.getArgument(0));
                delays.add(call.getArgument(1));
                return job;
            }).when(handler).scheduleInitialization(any(Runnable.class), anyLong());
        }
    }
}
