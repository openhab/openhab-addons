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
package org.openhab.binding.ipcamera.internal.onvif;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.ipcamera.internal.handler.IpCameraHandler;
import org.openhab.binding.ipcamera.internal.onvif.OnvifConnection.RequestType;

import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.BootstrapConfig;
import io.netty.channel.ChannelFuture;
import io.netty.channel.nio.NioEventLoopGroup;

/**
 * Tests the Netty resource lifecycle for {@link OnvifConnection}.
 *
 * @author Kai Kreuzer - Initial contribution
 */
class OnvifConnectionTest {
    @Test
    void disconnectWithoutRequestsDoesNotAllocateEventLoops() {
        try (var groups = mockConstruction(NioEventLoopGroup.class)) {
            var connection = new OnvifConnection(mock(IpCameraHandler.class), "127.0.0.1:2020", "", "");
            connection.disconnect();
            connection.connect(false);
            assertTrue(groups.constructed().isEmpty());
        }
    }

    @Test
    void disconnectShutsDownTheOnlyEventLoopGroupAfterLateReply() {
        var config = mock(BootstrapConfig.class);
        var future = mock(ChannelFuture.class);
        try (var groups = mockConstruction(NioEventLoopGroup.class);
                var bootstraps = mockConstruction(Bootstrap.class, (bootstrap, context) -> {
                    when(bootstrap.config()).thenReturn(config);
                    when(bootstrap.connect(any(InetSocketAddress.class))).thenReturn(future);
                })) {
            var connection = new OnvifConnection(mock(IpCameraHandler.class), "127.0.0.1:2020", "", "");
            connection.connect(true);
            connection.processReply(RequestType.GetSystemDateAndTime, "");
            connection.subscriptionXAddr = "http://127.0.0.1:1031/onvif/events";
            assertTrue(connection.isConnected());

            var group = groups.constructed().getLast();
            when(config.group()).thenReturn(group);
            connection.disconnect();
            connection.processReply(RequestType.GetSystemDateAndTime, "");
            connection.connect(true);

            assertFalse(connection.isConnected());
            assertEquals(1, groups.constructed().size());
            assertEquals(1, bootstraps.constructed().size());
            verify(bootstraps.constructed().getFirst()).connect(new InetSocketAddress("127.0.0.1", 1031));
            var shutdown = ArgumentCaptor.forClass(Runnable.class);
            verify(group).schedule(shutdown.capture(), eq(50L), eq(TimeUnit.MILLISECONDS));
            shutdown.getValue().run();
            verify(group).shutdownGracefully();
        }
    }
}
